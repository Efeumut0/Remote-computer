using System.Diagnostics;
using System.Reflection;
using System.Text.Json;
using PcRemoteAgent.Contracts;

// Only invoke the static listing handler; never construct the agent or touch user directories.
var method = typeof(PcRemoteAgent.Services.CommandExecutor).GetMethod("ExecuteFilesList", BindingFlags.NonPublic | BindingFlags.Static)!;
var fixture = Path.Combine(Path.GetTempPath(), "DesktopDirectoryListing-" + Guid.NewGuid().ToString("N"));
Directory.CreateDirectory(fixture);
var failed = 0;
var passed = 0;
try
{
    var large = Directory.CreateDirectory(Path.Combine(fixture, "large")).FullName;
    for (var i = 10019; i >= 0; i--)
        File.WriteAllText(Path.Combine(large, $"file-{i:D5}.txt"), "fixture");
    Directory.CreateDirectory(Path.Combine(large, "z-folder"));
    Directory.CreateDirectory(Path.Combine(large, "A-folder"));

    Test("opt-in page size and response fields", () =>
    {
        var timer = Stopwatch.StartNew();
        var page = List(new { path = large, pageSize = 100 });
        Check(page.GetProperty("entries").GetArrayLength() == 100, "pageSize must bound entries");
        Check(page.GetProperty("hasMore").GetBoolean(), "missing continuation");
        Check(page.GetProperty("sort").GetString() == "directories-first-name-ordinal-ignore-case", "sort contract");
        Check(!page.GetProperty("truncated").GetBoolean(), "10k fixture should fit snapshot");
        Check(page.GetProperty("snapshotCount").GetInt32() == 10022, "snapshot count");
        Check(timer.Elapsed < TimeSpan.FromSeconds(5), "initial page exceeded 5s regression budget");
        Console.WriteLine($"  Initial 10,022-entry page: {timer.ElapsedMilliseconds}ms");
    });

    Test("all pages sorted, unique, complete, replayable and stable after mutation", () =>
    {
        var first = List(new { path = large, pageSize = 137 });
        var cursor = first.GetProperty("nextCursor").GetString();
        var replay1 = List(new { path = large, pageSize = 137, cursor });
        File.WriteAllText(Path.Combine(large, "000-added-after-snapshot.txt"), "later");
        var replay2 = List(new { path = large, pageSize = 137, cursor });
        Check(replay1.GetRawText() == replay2.GetRawText(), "cursor replay must be stable");
        var names = new List<string>();
        var page = first;
        do
        {
            names.AddRange(page.GetProperty("entries").EnumerateArray().Select(e => e.GetProperty("name").GetString()!));
            cursor = page.TryGetProperty("nextCursor", out var nextCursor) ? nextCursor.GetString() : null;
            if (cursor is null) break;
            page = List(new { path = large, pageSize = 137, cursor });
        } while (true);
        Check(names.Count == 10022 && names.Distinct(StringComparer.Ordinal).Count() == 10022, "missing or duplicate entries");
        Check(names[0] == "A-folder" && names[1] == "z-folder", "directories first");
        for (var i = 0; i < 10020; i++) Check(names[i + 2] == $"file-{i:D5}.txt", "incorrect order");
        Check(!page.GetProperty("hasMore").GetBoolean(), "last page hasMore");
    });

    Test("invalid and cross-directory cursors fail", () =>
    {
        ExpectFailure(new { path = large, pageSize = 10, cursor = "garbage" });
        var cursor = List(new { path = large, pageSize = 10 }).GetProperty("nextCursor").GetString();
        ExpectFailure(new { path = fixture, pageSize = 10, cursor });
        ExpectFailure(new { path = large, pageSize = 10, cursor = cursor + "x" });
    });

    Test("normalized Windows paths accept the same cursor", () =>
    {
        var cursor = List(new { path = large, pageSize = 10 }).GetProperty("nextCursor").GetString();
        var page = List(new { path = large.ToUpperInvariant() + Path.DirectorySeparatorChar, pageSize = 10, cursor });
        Check(page.GetProperty("offset").GetInt32() == 10, "case/trailing separator normalization");
    });

    Test("page size clamps and malformed options fail", () =>
    {
        Check(List(new { path = large, pageSize = 100000 }).GetProperty("entries").GetArrayLength() == 500, "max page clamp");
        Check(List(new { path = large, pageSize = 0 }).GetProperty("entries").GetArrayLength() == 1, "min page clamp");
        ExpectFailure(new { path = large, pageSize = "100" });
        ExpectFailure(new { path = large, pageSize = 1.5 });
        ExpectFailure(new { path = large, cursor = "missing-pageSize" });
        ExpectFailure(new { path = large, pageSize = 10, cursor = 42 });
    });

    Test("empty directory completes without continuation", () =>
    {
        var empty = Directory.CreateDirectory(Path.Combine(fixture, "empty")).FullName;
        var page = List(new { path = empty, pageSize = 100 });
        Check(page.GetProperty("entries").GetArrayLength() == 0, "empty entries");
        Check(!page.TryGetProperty("nextCursor", out _), "empty continuation must be omitted");
        ExpectFailure(new { path = Path.Combine(empty, "missing"), pageSize = 10 });
    });

    Test("legacy schema and 200 entry limit remain", () =>
    {
        var legacy = List(new { path = large, limit = 3 });
        Check(legacy.GetProperty("entries").GetArrayLength() == 200, "legacy fixed limit");
        Check(!legacy.TryGetProperty("nextCursor", out _), "legacy response shape changed");
        Check(legacy.EnumerateObject().Count() == 4, "legacy fields");
        var entry = legacy.GetProperty("entries")[0];
        foreach (var key in new[] { "name", "fullPath", "isDirectory", "size", "modifiedAt", "iconBase64", "iconKind" })
            Check(entry.TryGetProperty(key, out _), "missing legacy field " + key);
    });

    Test("bounded snapshot marks truncation and pages only retained entries", () =>
    {
        var service = Service(3);
        var first = ServiceList(service, large, new { pageSize = 2 });
        Check(first.GetProperty("truncated").GetBoolean(), "entry bound silently dropped entries");
        Check(first.GetProperty("snapshotCount").GetInt32() == 3, "entry bound exceeded");
        var second = ServiceList(service, large, new { pageSize = 2, cursor = first.GetProperty("nextCursor").GetString() });
        Check(second.GetProperty("entries").GetArrayLength() == 1 && !second.GetProperty("hasMore").GetBoolean(), "bounded snapshot continuation");
    });

    Test("scan time budget and cancellation stop work", () =>
    {
        var service = Service(50000, TimeSpan.Zero);
        var page = ServiceList(service, large, new { pageSize = 100 });
        Check(page.GetProperty("truncated").GetBoolean() && page.GetProperty("snapshotCount").GetInt32() == 0,
            "exhausted scan budget must return explicit truncation");
        using var cts = new CancellationTokenSource();
        cts.Cancel();
        try
        {
            method.Invoke(null, new object[] { JsonSerializer.SerializeToElement(new { path = large, pageSize = 100 }), cts.Token });
            throw new Exception("cancellation ignored");
        }
        catch (TargetInvocationException ex) when (ex.InnerException is OperationCanceledException) { }
    });

    Test("expired and evicted cursors require restart", () =>
    {
        var clock = new ManualClock();
        var service = Service(100, lifetime: TimeSpan.FromMinutes(2), capacity: 1, clock: clock);
        var first = ServiceList(service, large, new { pageSize = 1 });
        var cursor = first.GetProperty("nextCursor").GetString();
        clock.Advance(TimeSpan.FromMinutes(2));
        ThrowsArgument(() => ServiceList(service, large, new { pageSize = 1, cursor }));
        cursor = ServiceList(service, large, new { pageSize = 1 }).GetProperty("nextCursor").GetString();
        ServiceList(service, large, new { pageSize = 1 });
        ThrowsArgument(() => ServiceList(service, large, new { pageSize = 1, cursor }));
    });

    Test("cursor-only continuation defaults to 100 and paged icons are omitted", () =>
    {
        var first = List(new { path = large, pageSize = 10 });
        var page = List(new { path = large, cursor = first.GetProperty("nextCursor").GetString() });
        Check(page.GetProperty("entries").GetArrayLength() == 100, "default page size");
        foreach (var entry in page.GetProperty("entries").EnumerateArray())
        {
            Check(entry.GetProperty("size").GetInt64() == 7, "native file length");
            Check(entry.GetProperty("modifiedAt").GetInt64() > 0, "native timestamp");
            Check(entry.GetProperty("iconBase64").ValueKind == JsonValueKind.Null, "shell icons must not be resolved");
        }
    });

    Test("cached pages survive directory removal without re-enumeration", () =>
    {
        var transient = Directory.CreateDirectory(Path.Combine(fixture, "transient")).FullName;
        File.WriteAllText(Path.Combine(transient, "a.txt"), "a");
        File.WriteAllText(Path.Combine(transient, "b.txt"), "b");
        var first = List(new { path = transient, pageSize = 1 });
        Directory.Delete(transient, true);
        var second = List(new { path = transient, pageSize = 1, cursor = first.GetProperty("nextCursor").GetString() });
        Check(second.GetProperty("entries")[0].GetProperty("name").GetString() == "b.txt", "snapshot re-enumerated removed directory");
    });

    Test("root favorites response stays unchanged with pagination options", () =>
    {
        // Read-only root/favorites calls; no writes outside fixture.
        var legacy = List(new { });
        var paged = List(new { pageSize = 100 });
        Check(legacy.GetRawText() == paged.GetRawText(), "root/favorites changed");
        Check(legacy.GetProperty("isRootListing").GetBoolean(), "root flag");
        Check(!paged.TryGetProperty("hasMore", out _), "root schema changed");
    });

    Test("Unicode names and equivalent relative paths retain ordering and cursor scope", () =>
    {
        var unicode = Directory.CreateDirectory(Path.Combine(fixture, "Unicode space ç")).FullName;
        foreach (var name in new[] { "文件.txt", "ç.txt", "B.txt", "a.txt" }) File.WriteAllText(Path.Combine(unicode, name), "x");
        var first = List(new { path = unicode, pageSize = 2 });
        Check(first.GetProperty("entries")[0].GetProperty("name").GetString() == "a.txt", "first ordinal name");
        Check(first.GetProperty("entries")[1].GetProperty("name").GetString() == "B.txt", "second ordinal name");
        var equivalent = Path.GetRelativePath(Environment.CurrentDirectory, unicode + "/../Unicode space ç/").Replace('\\', '/');
        var second = List(new { path = equivalent, pageSize = 2, cursor = first.GetProperty("nextCursor").GetString() });
        Check(second.GetProperty("entries")[0].GetProperty("name").GetString() == "ç.txt", "third ordinal name");
        Check(second.GetProperty("entries")[1].GetProperty("name").GetString() == "文件.txt", "fourth ordinal name");
        Check(second.GetProperty("path").GetString() == unicode, "response path should stay canonical across pages");
    });
}
finally
{
    // The GUID fixture is the only directory removed by the test.
    Directory.Delete(fixture, recursive: true);
}
Console.WriteLine($"{passed} passed, {failed} failed; temporary fixtures only.");
return failed == 0 ? 0 : 1;

CommandExecutionResult Invoke(object payload)
{
    var args = method.GetParameters().Length == 1
        ? new object[] { JsonSerializer.SerializeToElement(payload) }
        : new object[] { JsonSerializer.SerializeToElement(payload), CancellationToken.None };
    return (CommandExecutionResult)method.Invoke(null, args)!;
}
JsonElement List(object payload)
{
    var result = Invoke(payload);
    Check(result.Success, "listing failed: " + result.Error);
    return JsonSerializer.SerializeToElement(result.Payload);
}
void ExpectFailure(object payload) => Check(!Invoke(payload).Success, "invalid request accepted");
void Check(bool condition, string message) { if (!condition) throw new Exception(message); }
void Test(string name, Action action)
{
    try { action(); passed++; Console.WriteLine("PASS " + name); }
    catch (Exception ex) { failed++; Console.WriteLine("FAIL " + name + ": " + (ex.InnerException ?? ex).Message); }
}

object Service(int maxEntries, TimeSpan? scanBudget = null, TimeSpan? lifetime = null, int capacity = 4, TimeProvider? clock = null)
{
    var type = typeof(PcRemoteAgent.Services.CommandExecutor).Assembly.GetType("PcRemoteAgent.Services.DirectoryListingService", true)!;
    return Activator.CreateInstance(type, BindingFlags.Instance | BindingFlags.NonPublic, null,
        new object?[] { maxEntries, scanBudget, lifetime, capacity, clock }, null)!;
}
JsonElement ServiceList(object service, string path, object payload)
{
    var value = service.GetType().GetMethod("List", BindingFlags.Instance | BindingFlags.NonPublic)!
        .Invoke(service, new object[] { path, JsonSerializer.SerializeToElement(payload), CancellationToken.None });
    return JsonSerializer.SerializeToElement(value);
}
void ThrowsArgument(Action action)
{
    try { action(); }
    catch (TargetInvocationException ex) when (ex.InnerException is ArgumentException) { return; }
    throw new Exception("invalid cursor was accepted");
}

sealed class ManualClock : TimeProvider
{
    private long ticks;
    public override long TimestampFrequency => TimeSpan.TicksPerSecond;
    public override long GetTimestamp() => ticks;
    public void Advance(TimeSpan duration) => ticks += duration.Ticks;
}
