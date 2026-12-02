namespace PcRemoteAgent.Services.Reliability;

internal sealed class ReconnectBackoff
{
    private int _failures;

    public TimeSpan NextDelay(TimeSpan sessionDuration, double jitter)
    {
        if (sessionDuration >= TimeSpan.FromSeconds(60)) _failures = 0;
        var seconds = Math.Min(60, 2 * Math.Pow(2, Math.Min(_failures, 5)));
        _failures = Math.Min(_failures + 1, 6);
        // Keep randomness at the ceiling as well, so long outages do not synchronize agents.
        var random = Math.Clamp(jitter, 0, 1);
        return TimeSpan.FromSeconds(seconds == 60 ? 48 + random * 12 : seconds * (1 + random * 0.25));
    }
}
