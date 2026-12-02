using System.Text.Json;
using System.Security.Cryptography;
using System.Text;
using PcRemoteAgent.Contracts;

namespace PcRemoteAgent.Services.Reliability;

internal sealed class ReliableCommandMessage
{
    public string CommandId { get; init; } = "";
    public string CommandType { get; init; } = "";
    public JsonElement Payload { get; init; }
    public long? ExpiresAt { get; init; }

    public AgentEventEnvelope CreateAcknowledgement() => new() { Type = "command-ack", CommandId = CommandId };
}

internal sealed class CommandExecutionJournal(string directory)
{
    private static readonly JsonSerializerOptions JsonOptions = new(JsonSerializerDefaults.Web);

    private sealed class Entry
    {
        public string ScopeHash { get; init; } = "";
        public string CommandId { get; init; } = "";
        public long? ExpiresAt { get; init; }
        public AgentEventEnvelope? Result { get; set; }
        public bool Reported { get; set; }
    }

    public async Task RecoverAsync(string scope, Func<AgentEventEnvelope, CancellationToken, Task<bool>> send,
        CancellationToken cancellationToken)
    {
        if (!Directory.Exists(directory)) return;
        var scopeHash = Hash(scope);
        foreach (var path in Directory.EnumerateFiles(directory, "*.json"))
        {
            cancellationToken.ThrowIfCancellationRequested();
            using var lease = TryLock(path);
            if (lease is null) continue; // Another live process still owns execution.
            var entry = ReadEntry(path);
            if (entry is null || entry.ScopeHash != scopeHash || entry.Reported || string.IsNullOrWhiteSpace(entry.CommandId)) continue;
            if (entry.Result is null)
            {
                entry.Result = Ambiguous(entry.CommandId);
                WriteEntry(path, entry);
            }
            if (!await send(entry.Result, cancellationToken).ConfigureAwait(false)) return;
            entry.Reported = true;
            WriteEntry(path, entry);
        }
    }

    public void MarkReported(string scope, string commandId)
    {
        var path = GetPath(scope, commandId);
        using var lease = TryLock(path);
        if (lease is null) return; // Leaving it pending is safe; recovery can resubmit.
        var entry = ReadEntry(path);
        if (entry?.Result is null) return;
        entry.Reported = true;
        WriteEntry(path, entry);
    }

    public async Task<AgentEventEnvelope> ProcessAsync(string scope, ReliableCommandMessage command,
        Func<CancellationToken, Task<CommandExecutionResult>> execute,
        Func<CancellationToken, Task> acknowledge, CancellationToken cancellationToken)
    {
        if (string.IsNullOrWhiteSpace(command.CommandId) || string.IsNullOrWhiteSpace(command.CommandType))
            throw new InvalidDataException("Command identity and type are required.");
        cancellationToken.ThrowIfCancellationRequested();
        Directory.CreateDirectory(directory);
        var path = GetPath(scope, command.CommandId);
        using var lease = TryLock(path);
        if (lease is null)
        {
            await acknowledge(cancellationToken).ConfigureAwait(false);
            return ReadResult(path, command.CommandId);
        }
        FileStream reservation;
        try
        {
            // Exclusive create is also the cross-process execution fence. A crash may leave
            // an empty/torn reservation, which is deliberately treated as ambiguous.
            reservation = new FileStream(path, FileMode.CreateNew, FileAccess.Write, FileShare.None);
        }
        catch (IOException) when (File.Exists(path))
        {
            var prior = ReadResult(path, command.CommandId);
            await acknowledge(cancellationToken).ConfigureAwait(false);
            return prior;
        }

        using (reservation)
        {
            reservation.Write(JsonSerializer.SerializeToUtf8Bytes(new Entry
            {
                ScopeHash = Hash(scope), CommandId = command.CommandId, ExpiresAt = command.ExpiresAt,
            }, JsonOptions));
            reservation.Flush(flushToDisk: true);
        }
        await acknowledge(cancellationToken).ConfigureAwait(false);

        AgentEventEnvelope result;
        if (command.ExpiresAt is long expiry && expiry <= DateTimeOffset.UtcNow.ToUnixTimeMilliseconds())
        {
            result = Failure(command.CommandId, "expired", "Command expired before execution.");
        }
        else
        {
            try
            {
                cancellationToken.ThrowIfCancellationRequested();
                var executed = await execute(cancellationToken).ConfigureAwait(false);
                result = new AgentEventEnvelope
                {
                    Type = "command-result", CommandId = command.CommandId,
                    Success = executed.Success, Error = executed.Error, Payload = executed.Payload,
                };
            }
            catch (OperationCanceledException)
            {
                // Keep the durable reservation. Cancellation can occur after a side effect.
                throw;
            }
            catch (Exception)
            {
                result = Ambiguous(command.CommandId);
            }
        }

        // Complete before sending a result. A serialization/disk failure leaves the fence
        // intact, so a future delivery cannot execute a potentially completed side effect.
        WriteEntry(path, new Entry
        {
            ScopeHash = Hash(scope), CommandId = command.CommandId, ExpiresAt = command.ExpiresAt, Result = result,
        });
        return result;
    }

    private string GetPath(string scope, string commandId) => Path.Combine(directory,
        Hash(JsonSerializer.Serialize(new[] { scope, commandId })) + ".json");

    private static string Hash(string value) => Convert.ToHexString(SHA256.HashData(Encoding.UTF8.GetBytes(value)));

    private static FileStream? TryLock(string path)
    {
        try
        {
            return new FileStream(path + ".lock", FileMode.OpenOrCreate, FileAccess.ReadWrite, FileShare.None,
                1, FileOptions.DeleteOnClose);
        }
        catch (IOException exception) when ((exception.HResult & 0xFFFF) is 32 or 33) { return null; }
    }

    private static void WriteEntry(string path, Entry entry)
    {
        var bytes = JsonSerializer.SerializeToUtf8Bytes(entry, JsonOptions);
        var temporary = path + "." + Guid.NewGuid().ToString("N") + ".tmp";
        try
        {
            using (var output = new FileStream(temporary, FileMode.CreateNew, FileAccess.Write, FileShare.None))
            {
                output.Write(bytes);
                output.Flush(flushToDisk: true);
            }
            File.Replace(temporary, path, null);
        }
        finally
        {
            if (File.Exists(temporary)) File.Delete(temporary);
        }
    }

    private static AgentEventEnvelope ReadResult(string path, string commandId)
    {
        var result = ReadEntry(path)?.Result;
        return result?.Type == "command-result" && result.CommandId == commandId && result.Success.HasValue
            ? result : Ambiguous(commandId);
    }

    private static Entry? ReadEntry(string path)
    {
        try
        {
            using var input = new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.Read | FileShare.Delete);
            return JsonSerializer.Deserialize<Entry>(input, JsonOptions);
        }
        catch (Exception exception) when (exception is IOException or UnauthorizedAccessException or JsonException)
        {
            // Includes a concurrent writer, a torn record, or unreadable journal. Fail closed.
        }
        return null;
    }

    private static AgentEventEnvelope Ambiguous(string commandId) => Failure(commandId, "ambiguous",
        "Ambiguous command outcome: execution may have started; automatic replay is blocked.");

    private static AgentEventEnvelope Failure(string commandId, string status, string error) => new()
    {
        Type = "command-result", CommandId = commandId, Success = false, Error = error,
        Payload = new { status },
    };
}
