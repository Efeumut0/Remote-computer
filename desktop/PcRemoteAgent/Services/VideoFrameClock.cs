namespace PcRemoteAgent.Services;

/// <summary>Use observed frame spacing for RTP, including time spent in a slow software encoder.</summary>
public sealed class VideoFrameClock
{
    private long? _previous;
    public uint Next(long elapsedMilliseconds, uint initialDuration)
    {
        var duration = _previous is long previous ? elapsedMilliseconds - previous : initialDuration;
        _previous = elapsedMilliseconds;
        return (uint)Math.Clamp(duration, 1L, 1000L);
    }
}
