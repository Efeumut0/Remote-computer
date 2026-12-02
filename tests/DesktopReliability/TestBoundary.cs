namespace PcRemoteAgent.Configuration
{
    // HTTP boundary only: no registry access, real credentials, or installed agent state.
    public sealed class AgentSettings
    {
        public string WorkerBaseUrl { get; set; } = "https://example.invalid";
        public string MachineId { get; set; } = "test-machine";
        public string DeviceName { get; set; } = "test-device";
        public string Platform { get; set; } = "windows";
        public string AppVersion { get; set; } = "test";
        public string? PcId { get; set; } = "test-pc";
        public string? AgentSecret { get; set; }
    }
}
namespace PcRemoteAgent.Services
{
    internal static class AppLogger
    {
        public static void Warn(string source, string message) { }
    }
}
