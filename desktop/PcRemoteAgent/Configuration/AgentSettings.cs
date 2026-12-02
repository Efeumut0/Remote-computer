using Microsoft.Win32;

namespace PcRemoteAgent.Configuration;

public sealed class AgentSettings
{
    public string WorkerBaseUrl { get; set; } = string.Empty;

    public string MachineId { get; set; } = ResolveMachineId();

    public string DeviceName { get; set; } = Environment.MachineName;

    public string Platform { get; set; } = "windows";

    public string AppVersion { get; set; } = typeof(AgentSettings).Assembly.GetName().Version?.ToString() ?? "1.0.0";

    public string? PcId { get; set; }

    public string? AgentSecret { get; set; }

    public string? PairingCode { get; set; }

    public DateTimeOffset? PairingCodeExpiresAt { get; set; }

    public bool HasSeenFirstRunPrompt { get; set; }

    public bool AutoStartEnabled { get; set; }

    public static string GetCurrentMachineId()
    {
        return ResolveMachineId();
    }

    public bool RequiresMachineRebind()
    {
        var currentMachineId = GetCurrentMachineId();
        return !string.Equals(MachineId, currentMachineId, StringComparison.OrdinalIgnoreCase);
    }

    public void RebindToCurrentMachine()
    {
        MachineId = GetCurrentMachineId();
        DeviceName = Environment.MachineName;
        Platform = "windows";
        AppVersion = typeof(AgentSettings).Assembly.GetName().Version?.ToString() ?? "1.0.0";
        PcId = null;
        AgentSecret = null;
        PairingCode = null;
        PairingCodeExpiresAt = null;
    }

    private static string ResolveMachineId()
    {
        var machineGuid = Registry.GetValue(
            @"HKEY_LOCAL_MACHINE\SOFTWARE\Microsoft\Cryptography",
            "MachineGuid",
            string.Empty) as string;

        return string.IsNullOrWhiteSpace(machineGuid)
            ? Guid.NewGuid().ToString("N")
            : machineGuid.Trim();
    }
}
