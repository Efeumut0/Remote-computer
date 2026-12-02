namespace PcRemoteAgent.Services.Reliability;

internal sealed class PersistedValue(string initial)
{
    private readonly object _sync = new();
    private string _last = initial;

    public void SaveIfChanged(string value, Action save)
    {
        lock (_sync)
        {
            if (string.Equals(value, _last, StringComparison.Ordinal)) return;
            save();
            _last = value;
        }
    }
}
