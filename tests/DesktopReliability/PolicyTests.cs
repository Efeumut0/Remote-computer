using System.Text.Json;
using PcRemoteAgent.Contracts;
using PcRemoteAgent.Services.Reliability;

internal static class PolicyTests
{
    public static IEnumerable<(string, Func<Task>)> All()
    {
        yield return ("backend command-ack wire contract and optional epoch-ms expiry", () =>
        {
            var options = new JsonSerializerOptions(JsonSerializerDefaults.Web);
            var old = JsonSerializer.Deserialize<ReliableCommandMessage>("{\"type\":\"command\",\"commandId\":\"wire-id\",\"commandType\":\"effect\",\"createdAt\":100,\"payload\":{}}", options)!;
            Require(old.ExpiresAt is null && old.CommandId == "wire-id", "legacy envelope without expiresAt rejected");
            var modern = JsonSerializer.Deserialize<ReliableCommandMessage>("{\"type\":\"command\",\"commandId\":\"wire-id\",\"commandType\":\"effect\",\"expiresAt\":1793200000123,\"payload\":{}}", options)!;
            Require(modern.ExpiresAt == 1793200000123L, "expiry not read as epoch milliseconds");
            Require(JsonSerializer.Serialize(modern.CreateAcknowledgement(), options) == "{\"type\":\"command-ack\",\"commandId\":\"wire-id\"}", "ack differs from exact backend contract");
            return Task.CompletedTask;
        });
        yield return ("reconnect escalates, caps, resets only after stable session", () =>
        {
            var policy = new ReconnectBackoff();
            foreach (var seconds in new[] { 2, 4, 8, 16, 32, 48, 48 })
                Require(policy.NextDelay(TimeSpan.Zero, 0) == TimeSpan.FromSeconds(seconds), "incorrect retry growth");
            Require(policy.NextDelay(TimeSpan.FromSeconds(59), 0) == TimeSpan.FromSeconds(48), "short session reset backoff");
            Require(policy.NextDelay(TimeSpan.FromSeconds(60), 0) == TimeSpan.FromSeconds(2), "stable session did not reset");
            var jitter = new ReconnectBackoff();
            Require(jitter.NextDelay(TimeSpan.Zero, 1) > TimeSpan.FromSeconds(2), "jitter missing");
            for (var i = 0; i < 20; i++) Require(jitter.NextDelay(TimeSpan.Zero, 1) <= TimeSpan.FromSeconds(60), "jitter exceeds cap");
            return Task.CompletedTask;
        });
        yield return ("unchanged settings do not write; failed saves can retry", () =>
        {
            var tracker = new PersistedValue("initial");
            var writes = 0;
            tracker.SaveIfChanged("initial", () => writes++);
            Require(writes == 0, "unchanged registration writes settings");
            try { tracker.SaveIfChanged("changed", () => throw new IOException()); } catch (IOException) { }
            tracker.SaveIfChanged("changed", () => writes++);
            tracker.SaveIfChanged("changed", () => writes++);
            Require(writes == 1, "save tracking lost retry or repeated write");
            return Task.CompletedTask;
        });
        yield return ("jitter remains active at retry ceiling", () =>
        {
            var low = new ReconnectBackoff();
            var high = new ReconnectBackoff();
            TimeSpan a = default, b = default;
            for (var i = 0; i < 10; i++) { a = low.NextDelay(TimeSpan.Zero, 0); b = high.NextDelay(TimeSpan.Zero, 1); }
            Require(a >= TimeSpan.FromSeconds(2) && a < b && b <= TimeSpan.FromSeconds(60), "retry ceiling synchronizes clients without jitter");
            return Task.CompletedTask;
        });
        foreach (var mode in new[] { "completed", "crash", "expired", "legacy", "ack-failed", "throw", "corrupt", "concurrent" })
            yield return ($"journal {mode} preserves execution safety", async () =>
            {
                var dir = Path.Combine(Path.GetTempPath(), "desktop-journal-" + Guid.NewGuid().ToString("N"));
                Directory.CreateDirectory(dir);
                try
                {
                    var calls = 0;
                    var acks = 0;
                    var message = JsonSerializer.Deserialize<ReliableCommandMessage>(
                        "{\"commandId\":\"same\",\"commandType\":\"side-effect\",\"payload\":{},\"expiresAt\":" + (mode == "expired" ? "1" : "null") + "}", new JsonSerializerOptions(JsonSerializerDefaults.Web))!;
                    var journal = new CommandExecutionJournal(dir);
                    Task Ack(CancellationToken ct) { acks++; if (mode == "ack-failed") throw new IOException(); return Task.CompletedTask; }
                    Task<CommandExecutionResult> Execute(CancellationToken ct)
                    {
                        calls++;
                        Require(acks > 0, "execution occurred before acknowledgement");
                        if (mode == "crash") throw new OperationCanceledException();
                        if (mode == "throw") throw new IOException("after side effect");
                        return Task.FromResult(CommandExecutionResult.Completed(new { value = 42 }));
                    }
                    AgentEventEnvelope? first = null;
                    try { first = await journal.ProcessAsync("scope", message, Execute, Ack, default); }
                    catch (Exception) when (mode is "ack-failed" or "crash") { }
                    if (mode == "corrupt")
                    {
                        foreach (var file in Directory.GetFiles(dir, "*.json")) await File.WriteAllTextAsync(file, "broken");
                    }
                    // A fresh journal instance models process restart, not just an in-memory cache.
                    var next = new CommandExecutionJournal(dir);
                    var result = await next.ProcessAsync("scope", message, Execute, _ => Task.CompletedTask, default);
                    if (mode is "crash" or "throw" or "ack-failed" or "corrupt")
                    {
                        Require(result.Success == false && result.Error?.Contains("ambiguous", StringComparison.OrdinalIgnoreCase) == true, "incomplete command replayed or not marked ambiguous");
                        Require(calls == (mode == "ack-failed" ? 0 : 1), "side effect executed twice");
                    }
                    else if (mode == "expired") Require(calls == 0 && result.Success == false, "expired command executed");
                    else
                    {
                        Require(calls == 1 && result.Success == true, "duplicate re-executed");
                        Require(JsonSerializer.Serialize(first) == JsonSerializer.Serialize(result), "completed result was not replayed intact");
                    }
                    if (mode == "concurrent")
                    {
                        message = new ReliableCommandMessage { CommandId = "parallel", CommandType = "side-effect" };
                        await Task.WhenAll(Enumerable.Range(0, 12).Select(_ => new CommandExecutionJournal(dir).ProcessAsync("scope", message, Execute, Ack, default)));
                        Require(calls == 2, "concurrent deliveries executed more than once");
                    }
                }
                finally { Directory.Delete(dir, true); }
            });
    }
    private static void Require(bool value, string message) { if (!value) throw new Exception(message); }
}
