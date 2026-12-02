using System.Diagnostics;
using System.Globalization;
using System.IO.Enumeration;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.Json.Serialization;

namespace PcRemoteAgent.Services;

// Snapshots contain native directory-enumeration metadata, never shell icons or file contents.
// Bounds apply to scans, retained entries, retained path characters, and snapshot count.
internal sealed class DirectoryListingService
{
    internal const string Sort = "directories-first-name-ordinal-ignore-case";
    internal static DirectoryListingService Shared { get; } = new();
    private readonly object gate = new();
    private readonly SemaphoreSlim scans = new(2, 2);
    private readonly Dictionary<string, Snapshot> snapshots = new(StringComparer.Ordinal);
    private readonly byte[] key = RandomNumberGenerator.GetBytes(32);
    private readonly int maxEntries;
    private readonly int capacity;
    private readonly TimeSpan scanBudget;
    private readonly TimeSpan lifetime;
    private readonly TimeProvider clock;
    private const int MaxPathCharacters = 2_000_000;

    internal DirectoryListingService(int maxEntries = 50_000, TimeSpan? scanBudget = null,
        TimeSpan? lifetime = null, int capacity = 4, TimeProvider? clock = null)
    {
        if (maxEntries < 1 || capacity < 1) throw new ArgumentOutOfRangeException(nameof(maxEntries));
        this.maxEntries = maxEntries;
        this.capacity = capacity;
        this.scanBudget = scanBudget ?? TimeSpan.FromSeconds(2);
        this.lifetime = lifetime ?? TimeSpan.FromMinutes(2);
        this.clock = clock ?? TimeProvider.System;
    }

    internal DirectoryListingPage List(string path, JsonElement payload, CancellationToken cancellationToken)
    {
        cancellationToken.ThrowIfCancellationRequested();
        var pageSize = 100;
        if (payload.TryGetProperty("pageSize", out var size))
        {
            if (size.ValueKind != JsonValueKind.Number || !size.TryGetInt32(out pageSize))
                throw new ArgumentException("pageSize must be an integer.");
            pageSize = Math.Clamp(pageSize, 1, 500);
        }
        string? cursor = null;
        if (payload.TryGetProperty("cursor", out var cursorValue))
        {
            if (cursorValue.ValueKind != JsonValueKind.String || string.IsNullOrEmpty(cursorValue.GetString()))
                throw new ArgumentException("cursor must be a non-empty string.");
            cursor = cursorValue.GetString();
        }
        var normalizedPath = Path.TrimEndingDirectorySeparator(Path.GetFullPath(path));
        Snapshot snapshot;
        var offset = 0;
        if (cursor is null)
        {
            if (!scans.Wait(0, cancellationToken))
                throw new IOException("Directory listing busy; retry without cursor.");
            try { snapshot = Scan(normalizedPath, cancellationToken); }
            finally { scans.Release(); }
            lock (gate)
            {
                RemoveExpired();
                while (snapshots.Count >= capacity)
                    snapshots.Remove(snapshots.MinBy(pair => pair.Value.Created).Key);
                snapshots.Add(snapshot.Id, snapshot);
            }
        }
        else
        {
            var parts = cursor.Length <= 128 ? cursor.Split('.') : [];
            if (parts.Length != 3 || parts[0].Length != 32 ||
                !int.TryParse(parts[1], NumberStyles.None, CultureInfo.InvariantCulture, out offset) || offset <= 0 ||
                !CryptographicOperations.FixedTimeEquals(Encoding.ASCII.GetBytes(parts[2]),
                    Encoding.ASCII.GetBytes(Sign(parts[0] + "." + parts[1]))))
                throw new ArgumentException("Invalid directory cursor; restart without cursor.");
            lock (gate)
            {
                RemoveExpired();
                if (!snapshots.TryGetValue(parts[0], out snapshot!) ||
                    !StringComparer.OrdinalIgnoreCase.Equals(snapshot.Path, normalizedPath) || offset >= snapshot.Entries.Length)
                    throw new ArgumentException("Expired, evicted or mismatched directory cursor; restart without cursor.");
            }
        }
        cancellationToken.ThrowIfCancellationRequested();
        var entries = snapshot.Entries.Skip(offset).Take(pageSize).ToArray();
        var next = offset + entries.Length;
        var hasMore = next < snapshot.Entries.Length;
        var nextCursor = hasMore ? MakeCursor(snapshot.Id, next) : null;
        return new DirectoryListingPage(snapshot.Path, Directory.GetParent(snapshot.Path)?.FullName,
            entries, pageSize, offset, hasMore, nextCursor, snapshot.Entries.Length, snapshot.Truncated);
    }

    private Snapshot Scan(string path, CancellationToken cancellationToken)
    {
        var timer = Stopwatch.StartNew();
        var entries = new List<DirectoryListingEntry>();
        var characters = 0;
        var truncated = false;
        var enumerable = new FileSystemEnumerable<DirectoryListingEntry>(path,
            (ref FileSystemEntry entry) => new DirectoryListingEntry(entry.FileName.ToString(), entry.ToFullPath(),
                entry.IsDirectory, entry.IsDirectory ? 0 : entry.Length, entry.LastWriteTimeUtc.ToUnixTimeMilliseconds()),
            new EnumerationOptions { AttributesToSkip = 0, IgnoreInaccessible = false, RecurseSubdirectories = false });
        using var iterator = enumerable.GetEnumerator();
        while (true)
        {
            cancellationToken.ThrowIfCancellationRequested();
            // A native filesystem call cannot be interrupted; check both sides of each MoveNext.
            if (timer.Elapsed >= scanBudget) { truncated = true; break; }
            if (!iterator.MoveNext()) break;
            cancellationToken.ThrowIfCancellationRequested();
            var entry = iterator.Current;
            if (entries.Count >= maxEntries || characters + entry.fullPath.Length + entry.name.Length > MaxPathCharacters)
            { truncated = true; break; }
            entries.Add(entry);
            characters += entry.fullPath.Length + entry.name.Length;
            if (timer.Elapsed >= scanBudget) { truncated = true; break; }
        }
        cancellationToken.ThrowIfCancellationRequested();
        entries.Sort((left, right) =>
        {
            var type = right.isDirectory.CompareTo(left.isDirectory);
            if (type != 0) return type;
            var name = StringComparer.OrdinalIgnoreCase.Compare(left.name, right.name);
            return name != 0 ? name : StringComparer.Ordinal.Compare(left.name, right.name);
        });
        return new Snapshot(Guid.NewGuid().ToString("N"), path, entries.ToArray(), truncated, clock.GetTimestamp());
    }

    private void RemoveExpired()
    {
        foreach (var id in snapshots.Where(pair => clock.GetElapsedTime(pair.Value.Created) >= lifetime)
                     .Select(pair => pair.Key).ToArray())
            snapshots.Remove(id);
    }

    private string MakeCursor(string id, int offset)
    {
        var body = id + "." + offset.ToString(CultureInfo.InvariantCulture);
        return body + "." + Sign(body);
    }

    private string Sign(string body) => Convert.ToBase64String(HMACSHA256.HashData(key, Encoding.ASCII.GetBytes(body)))
        .TrimEnd('=').Replace('+', '-').Replace('/', '_');

    private sealed record Snapshot(string Id, string Path, DirectoryListingEntry[] Entries, bool Truncated, long Created);
}

internal sealed record DirectoryListingEntry(string name, string fullPath, bool isDirectory, long size, long modifiedAt)
{
    public string? iconBase64 => null;
    public string iconKind => isDirectory ? "folder" : "app";
}

internal sealed record DirectoryListingPage(string path, string? parentPath, DirectoryListingEntry[] entries,
    int pageSize, int offset, bool hasMore,
    [property: JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)] string? nextCursor,
    int snapshotCount, bool truncated)
{
    public bool isRootListing => false;
    public string sort => DirectoryListingService.Sort;
}
