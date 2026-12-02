using System.Diagnostics;
using System.Reflection;
using PcRemoteAgent.Contracts;
using PcRemoteAgent.Services.Reliability;

internal static class EdgeTests
{
    public static IEnumerable<(string, Func<Task>)> All()
    {
        yield return ("process exit after side effect recovers as ambiguous", async () =>
        {
            var dir = NewDirectory();
            try
            {
                var info = new ProcessStartInfo("dotnet") { UseShellExecute = false, CreateNoWindow = true };
                info.ArgumentList.Add(Assembly.GetExecutingAssembly().Location);
                info.ArgumentList.Add("--crash-journal");
                info.ArgumentList.Add(dir);
                using var child = Process.Start(info)!;
                await child.WaitForExitAsync().WaitAsync(TimeSpan.FromSeconds(20));
                Require(child.ExitCode == 23 && File.ReadAllText(Path.Combine(dir, "effect")) == "once", "child did not reach crash point");
                var journal = new CommandExecutionJournal(dir);
                AgentEventEnvelope? recovered = null;
                await journal.RecoverAsync("scope", (result, _) => { recovered = result; return Task.FromResult(true); }, default);
                Require(recovered?.Success == false && recovered.Error!.Contains("Ambiguous"), "actual crash outcome was not reported");
                var again = await journal.ProcessAsync("scope", Command(), _ => throw new Exception("re-execution"), _ => Task.CompletedTask, default);
                Require(again.Success == false && File.ReadAllText(Path.Combine(dir, "effect")) == "once", "crashed side effect replayed");
            }
            finally { Directory.Delete(dir, true); }
        });
        yield return ("active execution is not recovered by another journal", async () =>
        {
            var dir = NewDirectory();
            try
            {
                var started = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
                var release = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
                var calls = 0;
                var first = new CommandExecutionJournal(dir).ProcessAsync("scope", Command(), async _ =>
                {
                    calls++;
                    started.SetResult();
                    await release.Task;
                    return CommandExecutionResult.Completed(new { count = 1 });
                }, _ => Task.CompletedTask, default);
                await started.Task;
                try
                {
                    var other = new CommandExecutionJournal(dir);
                    var recovered = 0;
                    await other.RecoverAsync("scope", (_, _) => { recovered++; return Task.FromResult(true); }, default);
                    Require(recovered == 0, "live command misreported as interrupted");
                    var duplicate = await other.ProcessAsync("scope", Command(), _ => { calls++; throw new Exception(); }, _ => Task.CompletedTask, default);
                    Require(calls == 1 && duplicate.Success == false, "concurrent command executed again");
                }
                finally { release.SetResult(); }
                Require((await first).Success == true, "first command did not complete");
            }
            finally { Directory.Delete(dir, true); }
        });
        yield return ("failed results replay and identities are isolated", async () =>
        {
            var dir = NewDirectory();
            try
            {
                var calls = 0;
                var journal = new CommandExecutionJournal(dir);
                Task<CommandExecutionResult> Execute(CancellationToken _) { calls++; return Task.FromResult(CommandExecutionResult.Failed("expected failure", new { detail = 7 })); }
                var result = await journal.ProcessAsync("scope", Command(), Execute, _ => Task.CompletedTask, default);
                journal.MarkReported("scope", "same");
                var replay = await new CommandExecutionJournal(dir).ProcessAsync("scope", new ReliableCommandMessage
                { CommandId = "same", CommandType = "effect", ExpiresAt = 1 }, Execute, _ => Task.CompletedTask, default);
                Require(calls == 1 && replay.Success == false && replay.Error == "expected failure", "failed/now-expired duplicate re-executed");
                await journal.ProcessAsync("other", Command(), Execute, _ => Task.CompletedTask, default);
                Require(calls == 2, "different PC/backend identities collided");
            }
            finally { Directory.Delete(dir, true); }
        });
        yield return ("unavailable journal prevents ack and execution", async () =>
        {
            var dir = NewDirectory();
            try
            {
                var path = Path.Combine(dir, "not-a-directory");
                File.WriteAllText(path, "occupied");
                var effects = 0;
                try
                {
                    await new CommandExecutionJournal(path).ProcessAsync("scope", Command(), _ => { effects++; return Task.FromResult(CommandExecutionResult.Completed()); },
                        _ => { effects++; return Task.CompletedTask; }, default);
                    throw new Exception("storage failure was ignored");
                }
                catch (IOException) { }
                Require(effects == 0, "ack/execution preceded durable journal");
            }
            finally { Directory.Delete(dir, true); }
        });
        foreach (var mode in new[] { "unknown-length", "oversize", "no-target-cancel", "locked-target" })
            yield return ($"atomic import {mode}", async () =>
            {
                var dir = NewDirectory();
                try
                {
                    var path = Path.Combine(dir, "target");
                    if (mode != "no-target-cancel") File.WriteAllText(path, "old");
                    using var cts = new CancellationTokenSource();
                    if (mode == "no-target-cancel") cts.Cancel();
                    using var locked = mode == "locked-target" ? new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.None) : null;
                    using var input = new MemoryStream("new"u8.ToArray());
                    Exception? failure = null;
                    try { await AtomicFileImport.CopyAsync(input, path, mode == "unknown-length" ? null : mode == "oversize" ? 1 : 3, cts.Token); }
                    catch (Exception e) { failure = e; }
                    locked?.Dispose();
                    Require(Directory.GetFiles(dir).Length == (mode == "no-target-cancel" ? 0 : 1), "temporary file or partial target leaked");
                    if (mode != "no-target-cancel") Require(File.ReadAllText(path) == (mode == "unknown-length" ? "new" : "old"), "wrong destination contents");
                    Require(mode == "unknown-length" ? failure is null : failure is not null, "wrong import outcome");
                }
                finally { Directory.Delete(dir, true); }
            });
    }
    public static async Task CrashChildAsync(string directory)
    {
        await new CommandExecutionJournal(directory).ProcessAsync("scope", Command(), _ =>
        {
            File.WriteAllText(Path.Combine(directory, "effect"), "once");
            Environment.Exit(23); // Only this disposable test process exits; no running agent is touched.
            return Task.FromResult(CommandExecutionResult.Completed());
        }, _ => Task.CompletedTask, default);
    }
    private static ReliableCommandMessage Command() => new() { CommandId = "same", CommandType = "effect" };
    private static string NewDirectory()
    {
        var dir = Path.Combine(Path.GetTempPath(), "desktop-edge-" + Guid.NewGuid().ToString("N"));
        Directory.CreateDirectory(dir);
        return dir;
    }
    private static void Require(bool value, string message) { if (!value) throw new Exception(message); }
}
