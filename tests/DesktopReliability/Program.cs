using System.Net;
using PcRemoteAgent.Configuration;
using PcRemoteAgent.Services;

if (args is ["--crash-journal", var crashDirectory])
{
    await EdgeTests.CrashChildAsync(crashDirectory);
    return 2;
}

var tests = new List<(string Name, Func<Task> Run)>();
void Check(bool value, string message) { if (!value) throw new Exception(message); }
foreach (var mode in new[] { "short", "cancel", "error", "success" })
{
    tests.Add(($"R2 {mode} preserves or replaces destination atomically", async () =>
    {
        var dir = Path.Combine(Path.GetTempPath(), "desktop-reliability-" + Guid.NewGuid().ToString("N"));
        Directory.CreateDirectory(dir);
        try
        {
            var path = Path.Combine(dir, "target.bin");
            await File.WriteAllTextAsync(path, "original");
            using var cts = new CancellationTokenSource();
            using var http = new HttpClient(new Handler(() =>
            {
                var content = new StreamContent(new FaultStream(mode, cts));
                content.Headers.ContentLength = mode == "short" ? 100 : 3;
                return new HttpResponseMessage(HttpStatusCode.OK) { Content = content };
            }));
            Exception? failure = null;
            try { await new WorkerApiClient(http).DownloadAgentObjectToFileAsync(new AgentSettings(), "test", path, cts.Token); }
            catch (Exception e) { failure = e; }
            Check(await File.ReadAllTextAsync(path) == (mode == "success" ? "new" : "original"), "destination changed before validation");
            Check(mode == "success" ? failure is null : failure is not null, "missing transfer validation failure");
            Check(Directory.GetFiles(dir).Length == 1, "temporary file leaked");
        }
        finally { Directory.Delete(dir, true); }
    }));
}
tests.Add(("repeated health checks reuse one probe", async () =>
{
    var calls = 0;
    using var http = new HttpClient(new Handler(() => { calls++; return new(HttpStatusCode.OK) { Content = new StringContent("ok") }; }));
    var client = new WorkerApiClient(http);
    await client.ProbeHealthAsync("https://example.invalid", default);
    await client.ProbeHealthAsync("https://example.invalid", default);
    Check(calls == 1, "repeated health HTTP request");
}));

tests.AddRange(PolicyTests.All());
tests.AddRange(RecoveryTests.All());
tests.AddRange(EdgeTests.All());
var failed = 0;
foreach (var test in tests)
{
    try { await test.Run(); Console.WriteLine("PASS " + test.Name); }
    catch (Exception e) { failed++; Console.WriteLine("FAIL " + test.Name + ": " + e.Message); }
}
Console.WriteLine($"{tests.Count - failed}/{tests.Count} passed");
return failed == 0 ? 0 : 1;

sealed class Handler(Func<HttpResponseMessage> respond) : HttpMessageHandler
{
    protected override Task<HttpResponseMessage> SendAsync(HttpRequestMessage request, CancellationToken ct) => Task.FromResult(respond());
}
sealed class FaultStream(string mode, CancellationTokenSource cts) : MemoryStream("new"u8.ToArray())
{
    private bool read;
    public override ValueTask<int> ReadAsync(Memory<byte> buffer, CancellationToken ct = default)
    {
        if (read && mode == "error") throw new IOException("injected read failure");
        if (read && mode == "cancel") { cts.Cancel(); ct.ThrowIfCancellationRequested(); }
        read = true;
        return base.ReadAsync(buffer, ct);
    }
    public override async Task CopyToAsync(Stream destination, int bufferSize, CancellationToken ct)
    {
        var buffer = new byte[3];
        int count;
        while ((count = await ReadAsync(buffer.AsMemory(), ct)) != 0) await destination.WriteAsync(buffer.AsMemory(0, count), ct);
    }
}
