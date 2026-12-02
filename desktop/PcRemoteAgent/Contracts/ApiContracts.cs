using System.Text.Json;
using System.Text.Json.Serialization;

namespace PcRemoteAgent.Contracts;

public sealed class RegisterPcRequest
{
    public required string MachineId { get; init; }

    public required string DeviceName { get; init; }

    public required string Platform { get; init; }

    public required string AppVersion { get; init; }

    public string? AgentSecret { get; init; }
}

public sealed class PcSummary
{
    public required string Id { get; init; }

    public required string Name { get; init; }

    public required string Status { get; init; }

    public bool OwnerPaired { get; init; }

    public string? PairingCode { get; init; }

    public long? PairingCodeExpiresAt { get; init; }
}

public sealed class RegisterPcResponse
{
    public bool Ok { get; init; }

    public required PcSummary Pc { get; init; }

    public string? AgentSecret { get; init; }

    public required string WebsocketUrl { get; init; }
}

public sealed class PairingCodeResponse
{
    public bool Ok { get; init; }

    public required PcSummary Pc { get; init; }
}

public sealed class PendingCommandMessage
{
    public required string Type { get; init; }

    public required string CommandId { get; init; }

    public required string CommandType { get; init; }

    public JsonElement Payload { get; init; }

    public long CreatedAt { get; init; }
}

public sealed class AgentEventEnvelope
{
    public required string Type { get; init; }

    [JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)]
    public string? EventType { get; init; }

    [JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)]
    public string? CommandId { get; init; }

    [JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)]
    public bool? Success { get; init; }

    [JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)]
    public string? Error { get; init; }

    [JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)]
    public object? Payload { get; init; }
}

public sealed class CommandExecutionResult
{
    public static CommandExecutionResult Completed(object? payload = null) => new(true, null, payload);

    public static CommandExecutionResult Failed(string error, object? payload = null) => new(false, error, payload);

    private CommandExecutionResult(bool success, string? error, object? payload)
    {
        Success = success;
        Error = error;
        Payload = payload;
    }

    public bool Success { get; }

    public string? Error { get; }

    public object? Payload { get; }
}
