namespace PcRemoteAgent.Services;

internal static class AgentVisibilityService
{
    public const string HiddenFlagFileName = ".uzaktanbildirim-hidden.flag";

    public static string HiddenFlagPath => Path.Combine(AppContext.BaseDirectory, HiddenFlagFileName);

    public static bool IsHiddenModeEnabled()
    {
        return File.Exists(HiddenFlagPath);
    }

    public static object GetState()
    {
        return new
        {
            hidden = IsHiddenModeEnabled(),
            flagPath = HiddenFlagPath,
        };
    }

    public static object SetHiddenMode(bool hidden, string source)
    {
        var path = HiddenFlagPath;
        var directory = Path.GetDirectoryName(path);
        if (!string.IsNullOrWhiteSpace(directory))
        {
            Directory.CreateDirectory(directory);
        }

        if (hidden)
        {
            var text =
                $"hidden=true{Environment.NewLine}" +
                $"source={source}{Environment.NewLine}" +
                $"changedAt={DateTimeOffset.UtcNow:O}{Environment.NewLine}";
            File.WriteAllText(path, text);
        }
        else if (File.Exists(path))
        {
            File.Delete(path);
        }

        return GetState();
    }
}
