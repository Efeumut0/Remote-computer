# PC directory listing protocol and checks

Run from the workspace root on Windows with the .NET 10 SDK:

```powershell
dotnet run --project tests/DesktopDirectoryListing/DesktopDirectoryListing.csproj
```

The executable invokes the actual static `CommandExecutor.ExecuteFilesList` handler. It never constructs the agent, starts network connections, launches programs, or writes to user folders. Filesystem writes and deletion are restricted to its GUID-named temporary fixture. Root/favorites checks are read-only. The fixture contains 10,020 files and two directories. No physical device acceptance is implied.

## Request

Command type remains `files-list`. First page:

```json
{"path":"C:\\Users\\example\\Downloads","pageSize":100}
```

Continuation (keep the returned cursor verbatim):

```json
{"path":"C:\\Users\\example\\Downloads","pageSize":100,"cursor":"<nextCursor>"}
```

`pageSize` opts into pagination and must be a JSON integer; values are clamped to 1–500. A cursor also opts in; cursor-only continuations default to 100 entries. Omit `cursor` on the first request. Empty, null, non-string, tampered, expired, evicted, and cross-directory cursors fail the command with an error asking the client to restart without a cursor. A malformed `pageSize` fails rather than silently falling back to a costly legacy request. The handler returns the existing `CommandExecutionResult` success/error envelope.

No `pageSize` or `cursor` means the legacy fixed 200-entry listing (there was no configurable legacy `limit`). Its response schema, directories-first order, and icons are retained. Metadata and icon work happens after the 200-entry slice.

An absent, empty, or whitespace-only `path` always returns the existing root/drives/favorites listing with exactly its existing four fields, even if pagination options were supplied. Root listings have no pagination fields. Root/favorites construction is unchanged.

## Paged success payload

```json
{
  "path":"C:\\Users\\example\\Downloads",
  "parentPath":"C:\\Users\\example",
  "isRootListing":false,
  "entries":[{
    "name":"example.txt",
    "fullPath":"C:\\Users\\example\\Downloads\\example.txt",
    "isDirectory":false,
    "size":7,
    "modifiedAt":1790000000000,
    "iconBase64":null,
    "iconKind":"app"
  }],
  "pageSize":100,
  "offset":0,
  "hasMore":true,
  "nextCursor":"<opaque string>",
  "snapshotCount":123,
  "truncated":false,
  "sort":"directories-first-name-ordinal-ignore-case"
}
```

`entries` contains at most `pageSize` items. `nextCursor` is **omitted** on the last page; `hasMore` is false. Empty directories return zero entries, `snapshotCount:0`, and no continuation. `offset` is a zero-based informational response field; there is no numeric-offset request protocol. `parentPath` is null for a drive root.

Entry fields preserve the existing lower camel case names. Directory sizes are zero, timestamps are Unix milliseconds, and `iconKind` is `folder` or `app`. Paged entries always have `iconBase64:null`. No icon hashing, shell-icon extraction, file opening, or separate per-entry filesystem metadata probes occur in the paged scan: size, timestamp, and type come from native directory enumeration.

Names sort with directories first, then `OrdinalIgnoreCase`, with an ordinal tie-break for names differing only by case. Cursors are authenticated, process-local, and scoped to a canonical absolute Windows path and this fixed sort. Case, alternate separators, trailing separators, relative paths, and dot segments normalize to the same path. Snapshot metadata and membership stay fixed across pages, including after files change or the directory is removed. Cursors can be replayed to revisit pages; page size may change without changing snapshot membership. Starting without a cursor refreshes the snapshot.

## Bounds and incomplete listings

Each scan stops cooperatively after 2 seconds, 50,000 retained entries, or 2,000,000 total retained name/full-path characters. The cache retains at most four snapshots with a two-minute absolute lifetime, evicting the oldest on overflow. At most two scans execute concurrently; excess initial requests fail promptly with a retryable busy error. Continuations perform no directory enumeration. Cancellation propagates from command dispatch and is checked throughout enumeration.

`snapshotCount` counts retained entries, **not necessarily the directory's total**. `truncated:true` means the scan hit a bound. Such a snapshot is a sorted subset of the observed entries; it does not guarantee the globally first names. Its continuation reaches only retained entries. Show an incomplete-listing indication even when `hasMore:false`; refreshing is not guaranteed to reveal omitted entries. `truncated:false` means enumeration completed. Native filesystem calls cannot be forcibly interrupted, so the scan budget/cancellation checks cannot guarantee a hard deadline on an unresponsive filesystem. Sorting the bounded snapshot and serializing the page add some time after the scan.

## Coverage

The checks exercise opt-in and legacy schemas, all pages of the 10,022-entry fixture without duplicates, deterministic ordering and replay, snapshot stability after mutation/removal, invalid and mismatched cursors, Windows path normalization, Unicode names, page-size validation/clamping/default, empty/missing directories, entry metadata, icon omission, count/time bounds, cancellation, expiry, eviction, and unchanged root/favorites responses. The initial-page check has a five-second local regression budget; it is not a device or network acceptance test.
