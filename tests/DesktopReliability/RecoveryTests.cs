using System.Text.Json;
using PcRemoteAgent.Contracts;
using PcRemoteAgent.Services.Reliability;

internal static class RecoveryTests
{
    public static IEnumerable<(string, Func<Task>)> All()
    {
        foreach (var crash in new[] { false, true })
            yield return ($"reconnect reports {(crash ? "interrupted execution" : "unsent completion")} without backend redelivery", async () =>
            {
                var dir = Path.Combine(Path.GetTempPath(), "desktop-recovery-" + Guid.NewGuid().ToString("N"));
                Directory.CreateDirectory(dir);
                try
                {
                    var journal = new CommandExecutionJournal(dir);
                    var command = new ReliableCommandMessage { CommandId = "recover-me", CommandType = "effect" };
                    try
                    {
                        await journal.ProcessAsync("scope", command,
                            _ => crash ? throw new OperationCanceledException() : Task.FromResult(CommandExecutionResult.Completed(new { ok = 1 })),
                            _ => Task.CompletedTask, default);
                    }
                    catch (OperationCanceledException) { }
                    var sent = new List<AgentEventEnvelope>();
                    var restarted = new CommandExecutionJournal(dir);
                    await restarted.RecoverAsync("other-scope", (result, _) => { sent.Add(result); return Task.FromResult(true); }, default);
                    Require(sent.Count == 0, "recovery crossed backend/PC identity");
                    await restarted.RecoverAsync("scope", (result, _) => { sent.Add(result); return Task.FromResult(false); }, default);
                    Require(sent.Count == 1 && sent[0].CommandId == "recover-me", "lost recovery result");
                    Require(crash ? sent[0].Success == false && sent[0].Error!.Contains("Ambiguous") : sent[0].Success == true, "wrong recovered outcome");
                    await restarted.RecoverAsync("scope", (result, _) => { sent.Add(result); return Task.FromResult(true); }, default);
                    Require(sent.Count == 2, "failed send was not retried");
                    await restarted.RecoverAsync("scope", (result, _) => { sent.Add(result); return Task.FromResult(true); }, default);
                    Require(sent.Count == 2, "successfully submitted recovery repeated without redelivery");
                    var replay = await restarted.ProcessAsync("scope", command, _ => throw new Exception("must not execute"), _ => Task.CompletedTask, default);
                    Require(JsonSerializer.Serialize(replay) == JsonSerializer.Serialize(sent[0]), "recovery did not keep result for duplicate delivery");
                }
                finally { Directory.Delete(dir, true); }
            });
    }
    private static void Require(bool value, string message) { if (!value) throw new Exception(message); }
}
