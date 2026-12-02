namespace PcRemoteAgent.Services;

/// <summary>Content is scaled uniformly; codec alignment adds padding, never distortion.</summary>
public sealed record VideoGeometry(int SourceWidth, int SourceHeight, int ContentWidth, int ContentHeight,
    int EncodedWidth, int EncodedHeight, int CaptureX = 0, int CaptureY = 0)
{
    public static VideoGeometry Create(int width, int height, int maxWidth, int maxHeight, int captureX = 0, int captureY = 0)
    {
        ArgumentOutOfRangeException.ThrowIfNegativeOrZero(width);
        ArgumentOutOfRangeException.ThrowIfNegativeOrZero(height);
        var ratio = maxWidth > 0 && maxHeight > 0
            ? Math.Min(1.0, Math.Min(maxWidth / (double)width, maxHeight / (double)height)) : 1.0;
        var contentWidth = Math.Max(1, (int)Math.Round(width * ratio, MidpointRounding.AwayFromZero));
        var contentHeight = Math.Max(1, (int)Math.Round(height * ratio, MidpointRounding.AwayFromZero));
        return new(width, height, contentWidth, contentHeight,
            checked((contentWidth + 15) / 16 * 16), checked((contentHeight + 15) / 16 * 16), captureX, captureY);
    }
}
