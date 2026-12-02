using System.Text.Json;
using System.Text;
using PcRemoteAgent.Services;

namespace PcRemoteAgent.Configuration;

public sealed class SettingsStore
{
    private static readonly JsonSerializerOptions JsonOptions = new()
    {
        WriteIndented = true,
        PropertyNamingPolicy = JsonNamingPolicy.CamelCase,
    };

    private readonly string _settingsPath;

    public SettingsStore()
    {
        var appDirectory = Path.Combine(
            Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData),
            "UzaktanBildirim");

        Directory.CreateDirectory(appDirectory);
        _settingsPath = Path.Combine(appDirectory, "agent-settings.json");
    }

    public string SettingsPath => _settingsPath;

    public AgentSettings Load()
    {
        if (!File.Exists(_settingsPath))
        {
            var fresh = new AgentSettings();
            Save(fresh);
            return fresh;
        }

        try
        {
            var json = File.ReadAllText(_settingsPath);
            var settings = JsonSerializer.Deserialize<AgentSettings>(json, JsonOptions) ?? new AgentSettings();
            if (settings.RequiresMachineRebind())
            {
                AppLogger.Warn("SettingsStore", $"Makine kimligi degisti. Kayitli ajan kimligi sifirlaniyor. SettingsPath={_settingsPath}");
                settings.RebindToCurrentMachine();
                Save(settings);
            }

            return settings;
        }
        catch (Exception exception) when (exception is IOException or UnauthorizedAccessException or JsonException)
        {
            AppLogger.Error("SettingsStore", $"Ayar dosyasi okunamadi: {_settingsPath}", exception);
            BackupUnreadableSettingsFile();
            var fresh = new AgentSettings();
            Save(fresh);
            return fresh;
        }
    }

    public void Save(AgentSettings settings)
    {
        var json = JsonSerializer.Serialize(settings, JsonOptions);
        var directory = Path.GetDirectoryName(_settingsPath) ?? string.Empty;
        Directory.CreateDirectory(directory);

        var tempPath = Path.Combine(directory, $"agent-settings.{Guid.NewGuid():N}.tmp");
        File.WriteAllText(tempPath, json, new UTF8Encoding(encoderShouldEmitUTF8Identifier: false));

        try
        {
            if (File.Exists(_settingsPath))
            {
                File.Replace(tempPath, _settingsPath, null);
            }
            else
            {
                File.Move(tempPath, _settingsPath);
            }
        }
        catch
        {
            if (File.Exists(tempPath))
            {
                File.Copy(tempPath, _settingsPath, overwrite: true);
                File.Delete(tempPath);
            }
        }
    }

    private void BackupUnreadableSettingsFile()
    {
        try
        {
            if (!File.Exists(_settingsPath))
            {
                return;
            }

            var backupPath = Path.Combine(
                Path.GetDirectoryName(_settingsPath) ?? string.Empty,
                $"agent-settings.broken-{DateTime.Now:yyyyMMdd-HHmmss}.json");
            File.Copy(_settingsPath, backupPath, overwrite: false);
        }
        catch
        {
            // Best effort backup. If this fails we still recreate a clean settings file.
        }
    }
}
