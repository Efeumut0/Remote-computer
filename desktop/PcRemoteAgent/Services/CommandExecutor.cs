using System.Diagnostics;
using System.Collections.Concurrent;
using System.ComponentModel;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Imaging;
using System.Net;
using System.Net.Http;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Runtime.InteropServices;
using System.Text;
using System.Text.Json;
using System.Text.RegularExpressions;
using Microsoft.Win32;
using PcRemoteAgent.Configuration;
using PcRemoteAgent.Contracts;
using PcRemoteAgent.Interop;

namespace PcRemoteAgent.Services;

public sealed class CommandExecutor
{
    private const int MaxSmallFileBytes = 256 * 1024;
    private const int ShortcutIconPixels = 96;
    private const int ProcessIconPixels = 32;
    private const int UnicodeInputChunkSize = 64;
    private static readonly string LocalAppData = Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData);
    private static readonly string ProgramFiles = Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles);
    private static readonly string ProgramFilesX86 = Environment.GetFolderPath(Environment.SpecialFolder.ProgramFilesX86);
    private static readonly string AppData = Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData);
    private static readonly ConcurrentDictionary<string, string?> ProcessIconCache = new(StringComparer.OrdinalIgnoreCase);
    private static readonly ConcurrentDictionary<string, string?> FileIconCache = new(StringComparer.OrdinalIgnoreCase);
    private static readonly HttpClient MetadataHttpClient = CreateMetadataHttpClient();
    private static readonly HttpClient SystemInfoHttpClient = CreateSystemInfoHttpClient();
    private static readonly Regex HtmlTitleRegex = new("<title[^>]*>(?<value>.*?)</title>", RegexOptions.IgnoreCase | RegexOptions.Singleline | RegexOptions.Compiled);
    private static readonly Regex HtmlTagRegex = new("<(?<name>meta|link)\\b[^>]*>", RegexOptions.IgnoreCase | RegexOptions.Singleline | RegexOptions.Compiled);
    private static readonly Regex HtmlAttributeRegex = new("(?<name>[a-zA-Z_:][-a-zA-Z0-9_:.]*)\\s*=\\s*(?:\"(?<value1>[^\"]*)\"|'(?<value2>[^']*)'|(?<value3>[^\\s>]+))", RegexOptions.Compiled);
    private static readonly string[] HotkeyModifierOrder = ["LCTRL", "RCTRL", "LSHIFT", "RSHIFT", "LALT", "RALT", "LWIN", "RWIN"];
    private static readonly Dictionary<string, HotkeyKeySpec> HotkeyKeyMap = BuildHotkeyKeyMap();
    private static readonly object CpuSampleLock = new();
    private static ulong? LastCpuIdleTime;
    private static ulong? LastCpuKernelTime;
    private static ulong? LastCpuUserTime;

    private readonly Control _dispatcher;
    private readonly AgentSettings _settings;
    private readonly WorkerApiClient _workerApiClient;
    private readonly CameraCaptureService _cameraCaptureService;
    private readonly P2pSessionManager _p2pSessionManager;

    private sealed record RemoteFileEntry(string Name, string FullPath, bool IsDirectory, long Size, long ModifiedAt, string? IconBase64 = null, string? IconKind = null);
    private sealed record RemoteProcessEntry(int ProcessId, string ProcessName, string DisplayName, string WindowTitle, bool IsForeground, double MemoryMb, string? Publisher, string? IconBase64);
    private sealed record RemoteProcessIconEntry(int ProcessId, string ProcessName, bool HasIcon, string? IconBase64, string? Error = null);
    private sealed record InstalledApplicationEntry(string Id, string Name, string Target, string ShortcutType, string Source, string? Publisher = null, string? IconBase64 = null);
    private sealed record WebsiteMetadata(string? Title, string? IconBase64);
    private sealed record HotkeyKeySpec(string Id, string Label, Keys Key, bool IsModifier = false, bool IsExtended = false);

    public CommandExecutor(Control dispatcher, AgentSettings settings, WorkerApiClient workerApiClient)
    {
        _dispatcher = dispatcher;
        _settings = settings;
        _workerApiClient = workerApiClient;
        _cameraCaptureService = new CameraCaptureService(dispatcher);
        _p2pSessionManager = new P2pSessionManager(settings, dispatcher, ExecuteP2pInputAsync, ExecuteSystemInfoAsync, ExecuteProcessIcons);
    }

    public async Task<CommandExecutionResult> ExecuteAsync(string commandType, JsonElement payload, CancellationToken cancellationToken)
    {
        cancellationToken.ThrowIfCancellationRequested();

        return commandType switch
        {
            "lock" => ExecuteLock(),
            "shutdown" => ExecuteProcessCommand("shutdown", "/s /f /t 0"),
            "restart" => ExecuteProcessCommand("shutdown", "/r /f /t 0"),
            "logoff" => ExecuteProcessCommand("shutdown", "/l"),
            "volume" => ExecuteVolume(payload),
            "audio-devices" => ExecuteAudioDevices(),
            "audio-default-output" => ExecuteAudioDefaultOutput(payload),
            "media" => ExecuteMedia(payload),
            "agent-visibility" => ExecuteAgentVisibilityGet(),
            "agent-visibility-get" => ExecuteAgentVisibilityGet(),
            "agent-visibility-set" => ExecuteAgentVisibilitySet(payload),
            "app-launch" => ExecuteAppLaunch(payload),
            "app-focus" => ExecuteAppFocus(payload),
            "shortcut-run" => ExecuteShortcutRun(payload),
            "shortcut-inspect" => await ExecuteShortcutInspectAsync(payload, cancellationToken),
            "installed-apps-list" => await ExecuteInstalledAppsListAsync(payload, cancellationToken),
            "app-kill" => ExecuteAppKill(payload),
            "process-list" => ExecuteProcessList(payload),
            "process-icons" => ExecuteProcessIcons(payload),
            "system-info" => await ExecuteSystemInfoAsync(cancellationToken),
            "clipboard-set" => await ExecuteClipboardSetAsync(payload),
            "clipboard-get" => await ExecuteClipboardGetAsync(),
            "files-list" => ExecuteFilesList(payload, cancellationToken),
            "file-manage" => ExecuteFileManage(payload),
            "file-upload" => ExecuteFileUpload(payload),
            "file-download" => ExecuteFileDownload(payload),
            "file-upload-r2" => await ExecuteFileUploadFromR2Async(payload, cancellationToken),
            "file-download-r2" => await ExecuteFileDownloadToR2Async(payload, cancellationToken),
            "screenshot" => await ExecuteScreenshotAsync(payload, cancellationToken),
            "camera-list" => await ExecuteCameraListAsync(),
            "camera-snapshot" => await ExecuteCameraSnapshotAsync(payload, cancellationToken),
            "camera-live-start" => await ExecuteCameraLiveStartAsync(payload),
            "camera-live-frame" => await ExecuteCameraLiveFrameAsync(payload, cancellationToken),
            "camera-live-stop" => await ExecuteCameraLiveStopAsync(),
            "p2p-start" => _p2pSessionManager.StartSession(payload),
            "input-mouse" => ExecuteMouseInput(payload),
            "input-keyboard" => await ExecuteKeyboardInputAsync(payload),
            "macro-run" => await ExecuteMacroAsync(payload, cancellationToken),
            _ => CommandExecutionResult.Failed($"Desteklenmeyen komut: {commandType}"),
        };
    }

    private Task<CommandExecutionResult> ExecuteP2pInputAsync(string commandType, JsonElement payload, CancellationToken cancellationToken)
    {
        cancellationToken.ThrowIfCancellationRequested();
        return commandType switch
        {
            "input-mouse" => Task.FromResult(ExecuteMouseInput(payload)),
            "input-keyboard" => ExecuteKeyboardInputAsync(payload),
            _ => Task.FromResult(CommandExecutionResult.Failed($"Desteklenmeyen P2P input komutu: {commandType}")),
        };
    }

    public async Task<string> ReadClipboardTextAsync(CancellationToken cancellationToken = default)
    {
        const int maxAttempts = 6;
        for (var attempt = 1; attempt <= maxAttempts; attempt++)
        {
            cancellationToken.ThrowIfCancellationRequested();

            try
            {
                return await InvokeOnUiThreadAsync(() => Clipboard.ContainsText() ? Clipboard.GetText() : string.Empty)
                    .ConfigureAwait(false);
            }
            catch (ExternalException) when (attempt < maxAttempts)
            {
                await Task.Delay(TimeSpan.FromMilliseconds(35 * attempt), cancellationToken).ConfigureAwait(false);
            }
            catch (COMException) when (attempt < maxAttempts)
            {
                await Task.Delay(TimeSpan.FromMilliseconds(35 * attempt), cancellationToken).ConfigureAwait(false);
            }
        }

        return string.Empty;
    }

    private static CommandExecutionResult ExecuteLock()
    {
        return NativeMethods.LockWorkStation()
            ? CommandExecutionResult.Completed()
            : CommandExecutionResult.Failed("Ekran kilitlenemedi.");
    }

    private static CommandExecutionResult ExecuteProcessCommand(string fileName, string arguments)
    {
        Process.Start(new ProcessStartInfo
        {
            FileName = fileName,
            Arguments = arguments,
            UseShellExecute = true,
            CreateNoWindow = true,
        });

        return CommandExecutionResult.Completed();
    }

    private static CommandExecutionResult ExecuteVolume(JsonElement payload)
    {
        var action = ReadRequiredString(payload, "action");
        if (string.Equals(action, "get", StringComparison.OrdinalIgnoreCase))
        {
            return CommandExecutionResult.Completed(AudioDeviceService.GetAudioState());
        }

        if (string.Equals(action, "set", StringComparison.OrdinalIgnoreCase))
        {
            var level = ReadOptionalInt(payload, "level", 50);
            return CommandExecutionResult.Completed(AudioDeviceService.SetDefaultOutputVolume(level));
        }

        var repeat = Math.Clamp(ReadOptionalInt(payload, "steps", 1), 1, 20);

        byte key = action switch
        {
            "up" => NativeMethods.VK_VOLUME_UP,
            "down" => NativeMethods.VK_VOLUME_DOWN,
            "mute" => NativeMethods.VK_VOLUME_MUTE,
            _ => throw new InvalidOperationException("volume.action gecersiz."),
        };

        for (var index = 0; index < repeat; index++)
        {
            TapVirtualKey(key);
        }

        Thread.Sleep(80);
        return CommandExecutionResult.Completed(new
        {
            action,
            repeat,
            audio = AudioDeviceService.GetAudioState(),
        });
    }

    private static CommandExecutionResult ExecuteAudioDevices()
    {
        return CommandExecutionResult.Completed(AudioDeviceService.GetAudioState());
    }

    private static CommandExecutionResult ExecuteAudioDefaultOutput(JsonElement payload)
    {
        var deviceId = ReadRequiredString(payload, "deviceId");
        return CommandExecutionResult.Completed(AudioDeviceService.SetDefaultOutputDevice(deviceId));
    }

    private static CommandExecutionResult ExecuteMedia(JsonElement payload)
    {
        var action = ReadRequiredString(payload, "action");
        byte key = action switch
        {
            "play-pause" => NativeMethods.VK_MEDIA_PLAY_PAUSE,
            "next" => NativeMethods.VK_MEDIA_NEXT_TRACK,
            "previous" => NativeMethods.VK_MEDIA_PREV_TRACK,
            "stop" => NativeMethods.VK_MEDIA_STOP,
            _ => throw new InvalidOperationException("media.action gecersiz."),
        };

        TapVirtualKey(key);
        return CommandExecutionResult.Completed(new { action });
    }

    private static CommandExecutionResult ExecuteAgentVisibilityGet()
    {
        return CommandExecutionResult.Completed(AgentVisibilityService.GetState());
    }

    private static CommandExecutionResult ExecuteAgentVisibilitySet(JsonElement payload)
    {
        var hidden = payload.TryGetProperty("hidden", out var hiddenElement) && hiddenElement.ValueKind == JsonValueKind.True;
        return CommandExecutionResult.Completed(AgentVisibilityService.SetHiddenMode(hidden, "mobile-command"));
    }

    private static CommandExecutionResult ExecuteAppLaunch(JsonElement payload)
    {
        var requestedPath = ReadRequiredString(payload, "path");
        var arguments = ReadOptionalString(payload, "arguments");

        try
        {
            var launch = LaunchApplication(requestedPath, arguments);

            return CommandExecutionResult.Completed(new
            {
                path = requestedPath,
                requestedArguments = arguments,
                launchedAs = launch.FileName,
                launchedArguments = launch.Arguments,
            });
        }
        catch (Exception ex)
        {
            return CommandExecutionResult.Failed($"Uygulama baslatilamadi: {ex.Message}");
        }
    }

    private static CommandExecutionResult ExecuteAppFocus(JsonElement payload)
    {
        var processId = ReadOptionalInt(payload, "processId", 0);
        if (processId <= 0)
        {
            throw new InvalidOperationException("Odaklanacak process secilmedi.");
        }

        Process process;
        try
        {
            process = Process.GetProcessById(processId);
        }
        catch (ArgumentException)
        {
            return CommandExecutionResult.Failed("Process artik calismiyor.", new { processId, reason = "process-exited" });
        }

        using (process)
        {
            if (process.HasExited)
            {
                return CommandExecutionResult.Failed("Process artik calismiyor.", new { processId, reason = "process-exited" });
            }

            var candidates = FindWindowCandidatesForProcess(process);
            if (candidates.Count == 0)
            {
                return CommandExecutionResult.Failed(
                    "Bu process icin gorunur veya geri getirilebilir pencere bulunamadi.",
                    new { processId, processName = process.ProcessName, reason = "window-not-found" });
            }

            var attempts = new List<object>();
            foreach (var windowHandle in candidates)
            {
                var focused = TryFocusWindow(windowHandle, out var detail);
                attempts.Add(new
                {
                    handle = $"0x{windowHandle.ToInt64():X}",
                    title = GetWindowTitle(windowHandle),
                    detail,
                    focused,
                });

                if (focused)
                {
                    return CommandExecutionResult.Completed(new
                    {
                        processId,
                        processName = process.ProcessName,
                        handle = $"0x{windowHandle.ToInt64():X}",
                        title = GetWindowTitle(windowHandle),
                        candidates = candidates.Count,
                    });
                }
            }

            return CommandExecutionResult.Failed(
                "Pencere bulundu ama Windows odaga almayi engelledi.",
                new
                {
                    processId,
                    processName = process.ProcessName,
                    reason = "foreground-blocked",
                    candidates = candidates.Count,
                    attempts,
                });
        }
    }

    private static CommandExecutionResult ExecuteShortcutRun(JsonElement payload)
    {
        var requestedType = ReadRequiredString(payload, "shortcutType");
        var target = ReadOptionalString(payload, "target")?.Trim() ?? string.Empty;
        var arguments = ReadOptionalString(payload, "arguments");
        var title = ReadOptionalString(payload, "title");
        var shortcutType = NormalizeShortcutType(requestedType, target);

        if (shortcutType == "hotkey")
        {
            var hotkeyKeys = NormalizeHotkeyKeys(ReadRequiredStringArray(payload, "hotkeyKeys"));
            ValidateHotkeyKeys(hotkeyKeys);
            SendHotkeyCombination(hotkeyKeys);
            return CommandExecutionResult.Completed(new
            {
                title,
                shortcutType,
                hotkeyKeys,
                displayName = BuildHotkeyDisplayName(hotkeyKeys),
            });
        }

        try
        {
            ValidateShortcutTargetExists(shortcutType, target);
            var launch = LaunchShortcut(shortcutType, target, arguments);

            return CommandExecutionResult.Completed(new
            {
                title,
                shortcutType,
                target,
                requestedArguments = arguments,
                launchedAs = launch.FileName,
                launchedArguments = launch.Arguments,
            });
        }
        catch (Exception ex)
        {
            return CommandExecutionResult.Failed(MapLaunchError(ex, shortcutType, target));
        }
    }

    private static void ValidateShortcutTargetExists(string shortcutType, string target)
    {
        var trimmed = target.Trim().Trim('"');
        switch (shortcutType)
        {
            case "application":
                // Koklu (tam) bir yol verildiyse dosyanin gercekten var oldugunu dogrula; bos alias'lar shell'e birakilir.
                if ((trimmed.Contains(Path.DirectorySeparatorChar) || trimmed.Contains(Path.AltDirectorySeparatorChar))
                    && Path.IsPathRooted(trimmed)
                    && !File.Exists(trimmed)
                    && !Directory.Exists(trimmed))
                {
                    throw new FileNotFoundException($"Uygulama dosyasi bulunamadi: {trimmed}");
                }
                // Cikplak isim (ornegin "code", "notepad") ise App Paths / PATH'te var mi diye bak; yoksa net hata ver.
                if (!Path.IsPathRooted(trimmed)
                    && !trimmed.Contains(Path.DirectorySeparatorChar)
                    && !trimmed.Contains(Path.AltDirectorySeparatorChar)
                    && !IsKnownBrowserOrAppAlias(trimmed)
                    && !TryResolveExecutable(trimmed, out _))
                {
                    throw new FileNotFoundException(
                        $"'{trimmed}' calistirilabilir dosyasi PATH veya App Paths'te bulunamadi. Tam yolu (ornegin C:\\...\\uygulama.exe) girmeyi dene.");
                }
                break;
            case "folder":
                if (!Directory.Exists(trimmed))
                {
                    throw new DirectoryNotFoundException($"Klasor bulunamadi: {trimmed}");
                }
                break;
        }
    }

    private static bool IsKnownBrowserOrAppAlias(string name)
    {
        var alias = Path.GetFileNameWithoutExtension(name).ToLowerInvariant();
        return alias is "chrome" or "google-chrome" or "opera" or "spotify" or "discord";
    }

    private static bool TryResolveExecutable(string name, out string fullPath)
    {
        fullPath = string.Empty;
        var candidate = name.Trim().Trim('"');
        if (string.IsNullOrWhiteSpace(candidate))
        {
            return false;
        }

        var withExe = Path.HasExtension(candidate) ? candidate : candidate + ".exe";

        // 1) App Paths kayit defteri (Windows'un Process.Start icin PATH'ten once baktigi yer).
        foreach (var root in new[] { Registry.CurrentUser, Registry.LocalMachine })
        {
            try
            {
                using var key = root.OpenSubKey($@"SOFTWARE\Microsoft\Windows\CurrentVersion\App Paths\{withExe}");
                if (key?.GetValue(null) is string value && !string.IsNullOrWhiteSpace(value))
                {
                    var resolved = value.Trim().Trim('"');
                    if (File.Exists(resolved))
                    {
                        fullPath = resolved;
                        return true;
                    }
                }
            }
            catch
            {
                // Kayit defteri erisimi basarisiz olabilir; sessizce diger yollara gec.
            }
        }

        // 2) PATH ortam degiskeni.
        var pathEnv = Environment.GetEnvironmentVariable("PATH") ?? string.Empty;
        foreach (var directory in pathEnv.Split(Path.PathSeparator, StringSplitOptions.RemoveEmptyEntries))
        {
            try
            {
                var combined = Path.Combine(directory.Trim().Trim('"'), withExe);
                if (File.Exists(combined))
                {
                    fullPath = combined;
                    return true;
                }
            }
            catch
            {
                // Gecersiz PATH girdisi; atla.
            }
        }

        return false;
    }

    private static string MapLaunchError(Exception ex, string shortcutType, string target)
    {
        var detail = ex switch
        {
            Win32Exception win32 => win32.NativeErrorCode switch
            {
                2 => "Dosya bulunamadi",
                3 => "Yol bulunamadi",
                5 => "Erisim reddedildi (uygulama yonetici izni istiyor olabilir)",
                1155 => "Bu dosya turu icin varsayilan bir uygulama tanimli degil",
                1223 => "Islem iptal edildi (UAC penceresi reddedilmis olabilir)",
                _ => win32.Message,
            },
            FileNotFoundException => ex.Message,
            DirectoryNotFoundException => ex.Message,
            _ => ex.Message,
        };

        var targetHint = string.IsNullOrWhiteSpace(target) ? string.Empty : $" (hedef: {target.Trim()})";
        return $"Kisayol baslatilamadi: {detail}{targetHint}";
    }

    private static async Task<CommandExecutionResult> ExecuteShortcutInspectAsync(JsonElement payload, CancellationToken cancellationToken)
    {
        var requestedType = ReadRequiredString(payload, "shortcutType");
        var target = ReadOptionalString(payload, "target")?.Trim() ?? string.Empty;
        var shortcutType = NormalizeShortcutType(requestedType, target);

        if (shortcutType == "hotkey")
        {
            var hotkeyKeys = NormalizeHotkeyKeys(ReadRequiredStringArray(payload, "hotkeyKeys"));
            ValidateHotkeyKeys(hotkeyKeys);
            return CommandExecutionResult.Completed(new
            {
                shortcutType,
                displayName = BuildHotkeyDisplayName(hotkeyKeys),
                iconBase64 = (string?)null,
                iconKind = "hotkey",
                hotkeyKeys,
            });
        }

        var displayName = BuildShortcutDisplayName(shortcutType, target);
        var iconBase64 = ResolveShortcutIconBase64(shortcutType, target);

        if (shortcutType == "url")
        {
            var metadata = await FetchWebsiteMetadataAsync(target, cancellationToken).ConfigureAwait(false);
            displayName = metadata.Title ?? displayName;
            iconBase64 = metadata.IconBase64 ?? iconBase64;
        }

        return CommandExecutionResult.Completed(new
        {
            shortcutType,
            displayName,
            iconBase64,
            iconKind = ResolveShortcutIconKind(shortcutType, target, iconBase64),
        });
    }

    private static async Task<CommandExecutionResult> ExecuteInstalledAppsListAsync(JsonElement payload, CancellationToken cancellationToken)
    {
        var query = ReadOptionalString(payload, "query")?.Trim() ?? string.Empty;
        var applications = new Dictionary<string, InstalledApplicationEntry>(StringComparer.OrdinalIgnoreCase);

        foreach (var app in EnumerateStartMenuShortcuts())
        {
            applications.TryAdd($"{app.ShortcutType}|{app.Target}", app);
        }

        foreach (var app in await EnumerateStartAppsAsync(cancellationToken).ConfigureAwait(false))
        {
            applications.TryAdd($"{app.ShortcutType}|{app.Target}", app);
        }

        var filtered = applications.Values
            .Where(app => MatchesInstalledAppQuery(app, query))
            .OrderBy(app => app.Name, StringComparer.OrdinalIgnoreCase)
            .ThenBy(app => app.Source, StringComparer.OrdinalIgnoreCase)
            .ToArray();

        return CommandExecutionResult.Completed(new
        {
            applications = filtered,
            count = filtered.Length,
        });
    }

    private static CommandExecutionResult ExecuteAppKill(JsonElement payload)
    {
        if (payload.TryGetProperty("processIds", out var processIdsProperty) && processIdsProperty.ValueKind == JsonValueKind.Array)
        {
            var killed = new List<object>();
            var failed = new List<object>();
            foreach (var item in processIdsProperty.EnumerateArray())
            {
                if (!item.TryGetInt32(out var selectedProcessId))
                {
                    continue;
                }

                try
                {
                    using var process = Process.GetProcessById(selectedProcessId);
                    var selectedProcessName = process.ProcessName;
                    process.Kill(entireProcessTree: true);
                    killed.Add(new { processName = selectedProcessName, processId = selectedProcessId });
                }
                catch (Exception exception)
                {
                    failed.Add(new { processId = selectedProcessId, error = exception.Message });
                }
            }

            if (killed.Count == 0 && failed.Count > 0)
            {
                return CommandExecutionResult.Failed("Secili processler kapatilamadi.", new { killed, failed });
            }

            return CommandExecutionResult.Completed(new { killed = killed.Count, killedProcesses = killed, failed });
        }

        if (payload.TryGetProperty("processId", out var processIdProperty) && processIdProperty.TryGetInt32(out var processId))
        {
            using var process = Process.GetProcessById(processId);
            var processNameById = process.ProcessName;
            process.Kill(entireProcessTree: true);
            return CommandExecutionResult.Completed(new { processName = processNameById, processId, killed = 1 });
        }

        var processName = Path.GetFileNameWithoutExtension(ReadRequiredString(payload, "processName").Trim());
        var processes = Process.GetProcessesByName(processName);
        foreach (var process in processes)
        {
            using (process)
            {
                process.Kill(entireProcessTree: true);
            }
        }

        return CommandExecutionResult.Completed(new { processName, killed = processes.Length });
    }

    private static CommandExecutionResult ExecuteProcessList(JsonElement payload)
    {
        var scope = ReadOptionalString(payload, "scope")?.Trim().ToLowerInvariant() ?? "foreground";
        var includeIcons = ReadOptionalBool(payload, "includeIcons", scope != "all");
        return scope switch
        {
            "foreground" or "visible" => CommandExecutionResult.Completed(new
            {
                scope = "foreground",
                processes = GetVisibleProcesses(includeIcons),
            }),
            "all" => CommandExecutionResult.Completed(new
            {
                scope = "all",
                processes = GetAllProcesses(includeIcons),
            }),
            _ => CommandExecutionResult.Failed("process-list.scope gecersiz."),
        };
    }

    private static CommandExecutionResult ExecuteProcessIcons(JsonElement payload)
    {
        var processIds = ReadOptionalIntArray(payload, "processIds")
            .Where(processId => processId > 0)
            .Distinct()
            .Take(500)
            .ToArray();
        if (processIds.Length == 0)
        {
            return CommandExecutionResult.Completed(new { icons = Array.Empty<RemoteProcessIconEntry>(), count = 0 });
        }

        var icons = new List<RemoteProcessIconEntry>(processIds.Length);
        foreach (var processId in processIds)
        {
            try
            {
                using var process = Process.GetProcessById(processId);
                var iconBase64 = TryGetProcessIconBase64(process);
                icons.Add(new RemoteProcessIconEntry(
                    ProcessId: processId,
                    ProcessName: process.ProcessName,
                    HasIcon: !string.IsNullOrWhiteSpace(iconBase64),
                    IconBase64: iconBase64));
            }
            catch (Exception exception)
            {
                icons.Add(new RemoteProcessIconEntry(
                    ProcessId: processId,
                    ProcessName: string.Empty,
                    HasIcon: false,
                    IconBase64: null,
                    Error: exception.Message));
            }
        }

        var iconCount = icons.Count(icon => icon.HasIcon);
        if (iconCount != processIds.Length)
        {
            AppLogger.Info("Command", $"Process ikon istegi: istenen={processIds.Length}, yuklenen={iconCount}, bos={processIds.Length - iconCount}.");
        }

        return CommandExecutionResult.Completed(new
        {
            icons,
            count = icons.Count,
        });
    }

    private async Task<CommandExecutionResult> ExecuteSystemInfoAsync(CancellationToken cancellationToken)
    {
        var memoryStatus = new NativeMethods.MemoryStatusEx
        {
            dwLength = (uint)Marshal.SizeOf<NativeMethods.MemoryStatusEx>(),
        };

        NativeMethods.GlobalMemoryStatusEx(ref memoryStatus);
        var allProcesses = Process.GetProcesses();
        var totalProcessCount = allProcesses.Length;
        foreach (var process in allProcesses)
        {
            process.Dispose();
        }

        var drives = DriveInfo.GetDrives()
            .Where(drive => drive.IsReady)
            .Select(drive => new
            {
                name = drive.Name,
                label = string.IsNullOrWhiteSpace(drive.VolumeLabel) ? drive.Name : drive.VolumeLabel,
                format = drive.DriveFormat,
                driveType = drive.DriveType.ToString(),
                totalBytes = (long)drive.TotalSize,
                freeBytes = (long)drive.AvailableFreeSpace,
                usedBytes = (long)(drive.TotalSize - drive.AvailableFreeSpace),
                usedPercent = drive.TotalSize > 0
                    ? Math.Round((drive.TotalSize - drive.AvailableFreeSpace) * 100d / drive.TotalSize, 1)
                    : 0,
            })
            .OrderBy(drive => drive.name, StringComparer.OrdinalIgnoreCase)
            .ToArray();

        var networkAddresses = GetLocalIpv4Addresses();
        var networkInterfaces = GetNetworkInterfaceStats();
        var screenBounds = Screen.PrimaryScreen?.Bounds;
        var screens = Screen.AllScreens
            .Select(screen => new
            {
                deviceName = screen.DeviceName,
                primary = screen.Primary,
                x = screen.Bounds.X,
                y = screen.Bounds.Y,
                width = screen.Bounds.Width,
                height = screen.Bounds.Height,
                workingWidth = screen.WorkingArea.Width,
                workingHeight = screen.WorkingArea.Height,
            })
            .ToArray();
        var bootTime = DateTimeOffset.Now - TimeSpan.FromMilliseconds(Environment.TickCount64);
        var operatingSystem = GetOperatingSystemInfo();
        var externalIpAddress = await TryGetExternalIpAddressAsync(cancellationToken).ConfigureAwait(false);
        var processorName = GetProcessorName();
        var cpuUsagePercent = GetSystemCpuPercent();

        return CommandExecutionResult.Completed(new
        {
            machineName = Environment.MachineName,
            userName = Environment.UserName,
            domainName = Environment.UserDomainName,
            osName = operatingSystem.Name,
            osDescription = operatingSystem.Description,
            osVersion = operatingSystem.Version,
            osBuild = operatingSystem.Build,
            osDisplayVersion = operatingSystem.DisplayVersion,
            is64Bit = Environment.Is64BitOperatingSystem,
            processorCount = Environment.ProcessorCount,
            processorName,
            cpu = new
            {
                name = processorName,
                totalUsagePercent = cpuUsagePercent,
                logicalProcessorCount = Environment.ProcessorCount,
            },
            appVersion = typeof(CommandExecutor).Assembly.GetName().Version?.ToString() ?? "1.0.0",
            currentTime = DateTimeOffset.Now.ToUnixTimeMilliseconds(),
            bootTime = bootTime.ToUnixTimeMilliseconds(),
            uptimeSeconds = Environment.TickCount64 / 1000,
            memory = new
            {
                totalBytes = (long)memoryStatus.ullTotalPhys,
                availableBytes = (long)memoryStatus.ullAvailPhys,
                usedBytes = (long)(memoryStatus.ullTotalPhys - memoryStatus.ullAvailPhys),
                memoryLoadPercent = (int)memoryStatus.dwMemoryLoad,
            },
            screen = screenBounds is null
                ? null
                : new
                {
                    width = screenBounds.Value.Width,
                    height = screenBounds.Value.Height,
                },
            screens,
            processes = new
            {
                total = totalProcessCount,
                visible = GetVisibleProcesses(includeIcons: false).Count,
            },
            drives,
            networkAddresses,
            networkInterfaces,
            externalIpAddress = externalIpAddress ?? string.Empty,
        });
    }

    private static string[] GetLocalIpv4Addresses()
    {
        return NetworkInterface.GetAllNetworkInterfaces()
            .Where(network => network.OperationalStatus == OperationalStatus.Up)
            .SelectMany(network => network.GetIPProperties().UnicastAddresses)
            .Where(address =>
                address.Address.AddressFamily == AddressFamily.InterNetwork &&
                !System.Net.IPAddress.IsLoopback(address.Address))
            .Select(address => address.Address.ToString())
            .Distinct(StringComparer.OrdinalIgnoreCase)
            .Take(10)
            .ToArray();
    }

    private static object[] GetNetworkInterfaceStats()
    {
        return NetworkInterface.GetAllNetworkInterfaces()
            .Where(network => network.OperationalStatus == OperationalStatus.Up)
            .Select(network =>
            {
                try
                {
                    var properties = network.GetIPProperties();
                    var stats = network.GetIPv4Statistics();
                    var addresses = properties.UnicastAddresses
                        .Where(address => !IPAddress.IsLoopback(address.Address))
                        .Select(address => address.Address.ToString())
                        .Distinct(StringComparer.OrdinalIgnoreCase)
                        .ToArray();
                    return new
                    {
                        name = network.Name,
                        description = network.Description,
                        type = network.NetworkInterfaceType.ToString(),
                        speedBitsPerSecond = network.Speed,
                        bytesReceived = (long)stats.BytesReceived,
                        bytesSent = (long)stats.BytesSent,
                        addresses,
                    };
                }
                catch
                {
                    return null;
                }
            })
            .Where(network => network is not null)
            .Cast<object>()
            .ToArray();
    }

    private static string GetProcessorName()
    {
        try
        {
            using var processorKey = Microsoft.Win32.Registry.LocalMachine.OpenSubKey(@"HARDWARE\DESCRIPTION\System\CentralProcessor\0");
            return processorKey?.GetValue("ProcessorNameString")?.ToString()?.Trim() ?? string.Empty;
        }
        catch
        {
            return string.Empty;
        }
    }

    private static double GetSystemCpuPercent()
    {
        if (!NativeMethods.GetSystemTimes(out var idleTime, out var kernelTime, out var userTime))
        {
            return 0;
        }

        var idle = FileTimeToUInt64(idleTime);
        var kernel = FileTimeToUInt64(kernelTime);
        var user = FileTimeToUInt64(userTime);

        lock (CpuSampleLock)
        {
            if (LastCpuIdleTime is null || LastCpuKernelTime is null || LastCpuUserTime is null)
            {
                LastCpuIdleTime = idle;
                LastCpuKernelTime = kernel;
                LastCpuUserTime = user;
                return 0;
            }

            var idleDelta = idle - LastCpuIdleTime.Value;
            var kernelDelta = kernel - LastCpuKernelTime.Value;
            var userDelta = user - LastCpuUserTime.Value;
            LastCpuIdleTime = idle;
            LastCpuKernelTime = kernel;
            LastCpuUserTime = user;

            var total = kernelDelta + userDelta;
            if (total == 0)
            {
                return 0;
            }

            var busy = total > idleDelta ? total - idleDelta : 0;
            return Math.Round(busy * 100d / total, 1);
        }
    }

    private static ulong FileTimeToUInt64(NativeMethods.FILETIME fileTime)
    {
        return ((ulong)fileTime.dwHighDateTime << 32) | fileTime.dwLowDateTime;
    }

    private static (string Name, string Version, string Description, string Build, string DisplayVersion) GetOperatingSystemInfo()
    {
        var version = Environment.OSVersion.Version;
        var build = version.Build > 0 ? version.Build.ToString(System.Globalization.CultureInfo.InvariantCulture) : string.Empty;
        var displayVersion = string.Empty;
        var runtimeDescription = RuntimeInformation.OSDescription;
        var name = runtimeDescription;

        try
        {
            using var currentVersionKey = Microsoft.Win32.Registry.LocalMachine.OpenSubKey(@"SOFTWARE\Microsoft\Windows NT\CurrentVersion");
            var productName = currentVersionKey?.GetValue("ProductName")?.ToString()?.Trim();
            var currentBuild = currentVersionKey?.GetValue("CurrentBuildNumber")?.ToString()?.Trim();
            var currentDisplayVersion = currentVersionKey?.GetValue("DisplayVersion")?.ToString()?.Trim();
            var releaseId = currentVersionKey?.GetValue("ReleaseId")?.ToString()?.Trim();

            if (!string.IsNullOrWhiteSpace(productName))
            {
                name = productName;
            }

            if (!string.IsNullOrWhiteSpace(currentBuild))
            {
                build = currentBuild;
            }

            displayVersion = !string.IsNullOrWhiteSpace(currentDisplayVersion)
                ? currentDisplayVersion
                : releaseId ?? string.Empty;
        }
        catch
        {
            // Registry access can fail on some locked-down systems; keep runtime fallbacks.
        }

        if (version.Major >= 10
            && int.TryParse(build, System.Globalization.NumberStyles.Integer, System.Globalization.CultureInfo.InvariantCulture, out var buildNumber)
            && buildNumber >= 22000)
        {
            if (name.Contains("Windows 10", StringComparison.OrdinalIgnoreCase))
            {
                name = Regex.Replace(name, "Windows 10", "Windows 11", RegexOptions.IgnoreCase);
            }
            else if (!name.Contains("Windows 11", StringComparison.OrdinalIgnoreCase))
            {
                name = "Windows 11";
            }
        }

        var versionText = !string.IsNullOrWhiteSpace(displayVersion)
            ? $"{displayVersion} (Build {build})"
            : version.ToString();
        var description = string.IsNullOrWhiteSpace(name) ? runtimeDescription : $"{name} {versionText}".Trim();
        return (name, versionText, description, build, displayVersion);
    }

    private static async Task<string?> TryGetExternalIpAddressAsync(CancellationToken cancellationToken)
    {
        try
        {
            using var request = new HttpRequestMessage(HttpMethod.Get, "https://www.cloudflare.com/cdn-cgi/trace");
            using var response = await SystemInfoHttpClient.SendAsync(request, HttpCompletionOption.ResponseHeadersRead, cancellationToken).ConfigureAwait(false);
            if (!response.IsSuccessStatusCode)
            {
                return null;
            }

            var body = await response.Content.ReadAsStringAsync(cancellationToken).ConfigureAwait(false);
            foreach (var line in body.Split(new[] { '\r', '\n' }, StringSplitOptions.RemoveEmptyEntries))
            {
                if (line.StartsWith("ip=", StringComparison.OrdinalIgnoreCase))
                {
                    return line[3..].Trim();
                }
            }
        }
        catch
        {
            // External IP is nice-to-have; ignore probe failures.
        }

        return null;
    }
    private async Task<CommandExecutionResult> ExecuteClipboardSetAsync(JsonElement payload)
    {
        var text = ReadRequiredString(payload, "text");
        return await InvokeOnUiThreadAsync(() =>
        {
            Clipboard.SetText(text);
            return CommandExecutionResult.Completed(new { length = text.Length });
        });
    }

    private async Task<CommandExecutionResult> ExecuteClipboardGetAsync()
    {
        return await InvokeOnUiThreadAsync(() =>
        {
            var text = Clipboard.ContainsText() ? Clipboard.GetText() : string.Empty;
            return CommandExecutionResult.Completed(new { text });
        });
    }

    private static CommandExecutionResult ExecuteFilesList(JsonElement payload, CancellationToken cancellationToken = default)
    {
        cancellationToken.ThrowIfCancellationRequested();
        var path = ReadOptionalString(payload, "path")?.Trim();
        if (string.IsNullOrWhiteSpace(path))
        {
            var rootEntries = GetRootEntries();
            return CommandExecutionResult.Completed(new
            {
                path = string.Empty,
                parentPath = (string?)null,
                isRootListing = true,
                entries = rootEntries,
            });
        }

        if (payload.ValueKind == JsonValueKind.Object &&
            (payload.TryGetProperty("pageSize", out _) || payload.TryGetProperty("cursor", out _)))
        {
            try
            {
                return CommandExecutionResult.Completed(DirectoryListingService.Shared.List(path, payload, cancellationToken));
            }
            catch (Exception ex) when (ex is ArgumentException or IOException or UnauthorizedAccessException)
            {
                return CommandExecutionResult.Failed(ex.Message);
            }
        }

        if (!Directory.Exists(path))
        {
            return CommandExecutionResult.Failed("Klasor bulunamadi.");
        }

        // Enumeration already supplies attributes. Sort and slice before metadata/icon work.
        var entries = new DirectoryInfo(path).EnumerateFileSystemInfos()
            .Select(entry => { cancellationToken.ThrowIfCancellationRequested(); return entry; })
            .OrderByDescending(entry => (entry.Attributes & FileAttributes.Directory) != 0)
            .ThenBy(entry => entry.Name, StringComparer.OrdinalIgnoreCase)
            .Take(200)
            .Select(entryInfo =>
            {
                cancellationToken.ThrowIfCancellationRequested();
                var entry = Path.Combine(path, entryInfo.Name);
                var isDirectory = (entryInfo.Attributes & FileAttributes.Directory) != 0;
                var info = entryInfo as FileInfo;
                var modifiedAt = ToUnixTimeMilliseconds(entryInfo.LastWriteTimeUtc);
                return new
                {
                    name = Path.GetFileName(entry),
                    fullPath = entry,
                    isDirectory,
                    size = info?.Length ?? 0,
                    modifiedAt,
                    iconBase64 = ResolveFileEntryIconBase64(entry, isDirectory),
                    iconKind = ResolveFileEntryIconKind(entry, isDirectory),
                };
            })
            .ToArray();

        var directoryInfo = Directory.GetParent(path);

        return CommandExecutionResult.Completed(new
        {
            path,
            parentPath = directoryInfo?.FullName,
            isRootListing = false,
            entries,
        });
    }

    private static IReadOnlyList<RemoteFileEntry> GetRootEntries()
    {
        var entries = new List<RemoteFileEntry>();

        foreach (var drive in DriveInfo.GetDrives().Where(drive => drive.IsReady))
        {
            entries.Add(new RemoteFileEntry(
                Name: string.IsNullOrWhiteSpace(drive.VolumeLabel)
                    ? drive.Name
                    : $"{drive.VolumeLabel} ({drive.Name.TrimEnd(Path.DirectorySeparatorChar)})",
                FullPath: drive.RootDirectory.FullName,
                IsDirectory: true,
                Size: 0,
                ModifiedAt: 0,
                IconKind: "drive"));
        }

        var knownFolders = new[]
        {
            Environment.GetFolderPath(Environment.SpecialFolder.DesktopDirectory),
            Environment.GetFolderPath(Environment.SpecialFolder.MyDocuments),
            Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.UserProfile), "Downloads"),
        };

        foreach (var folder in knownFolders
                     .Where(path => !string.IsNullOrWhiteSpace(path) && Directory.Exists(path))
                     .Distinct(StringComparer.OrdinalIgnoreCase))
        {
            entries.Add(new RemoteFileEntry(
                Name: Path.GetFileName(folder.TrimEnd(Path.DirectorySeparatorChar)),
                FullPath: folder,
                IsDirectory: true,
                Size: 0,
                ModifiedAt: ToUnixTimeMilliseconds(Directory.GetLastWriteTimeUtc(folder)),
                IconKind: "folder"));
        }

        return entries
            .OrderBy(entry => entry.Name, StringComparer.OrdinalIgnoreCase)
            .ToArray();
    }

    private static CommandExecutionResult ExecuteFileManage(JsonElement payload)
    {
        var action = ReadRequiredString(payload, "action").Trim().ToLowerInvariant();
        return action switch
        {
            "create-folder" => ExecuteCreateFolder(payload),
            "rename" => ExecuteRenamePath(payload),
            "delete" => ExecuteDeletePath(payload),
            _ => CommandExecutionResult.Failed("file-manage.action gecersiz."),
        };
    }

    private static CommandExecutionResult ExecuteCreateFolder(JsonElement payload)
    {
        try
        {
            var path = ReadRequiredString(payload, "path");
            Directory.CreateDirectory(path);
            return CommandExecutionResult.Completed(new { action = "create-folder", path });
        }
        catch (Exception ex)
        {
            return CommandExecutionResult.Failed($"Klasor olusturulamadi: {ex.Message}");
        }
    }

    private static CommandExecutionResult ExecuteRenamePath(JsonElement payload)
    {
        var path = ReadRequiredString(payload, "path");
        var newPath = ReadOptionalString(payload, "newPath");
        var newName = ReadOptionalString(payload, "newName");

        if (string.IsNullOrWhiteSpace(newPath) && string.IsNullOrWhiteSpace(newName))
        {
            return CommandExecutionResult.Failed("Yeni yol veya yeni ad gerekli.");
        }

        var resolvedNewPath = string.IsNullOrWhiteSpace(newPath)
            ? Path.Combine(Path.GetDirectoryName(path) ?? string.Empty, newName!)
            : newPath!;

        if (File.Exists(path))
        {
            File.Move(path, resolvedNewPath, overwrite: false);
        }
        else if (Directory.Exists(path))
        {
            Directory.Move(path, resolvedNewPath);
        }
        else
        {
            return CommandExecutionResult.Failed("Yol bulunamadi.");
        }

        return CommandExecutionResult.Completed(new
        {
            action = "rename",
            path,
            newPath = resolvedNewPath,
        });
    }

    private static CommandExecutionResult ExecuteDeletePath(JsonElement payload)
    {
        try
        {
            var path = ReadRequiredString(payload, "path");
            var recursive = ReadOptionalBool(payload, "recursive", true);

            if (File.Exists(path))
            {
                File.Delete(path);
                return CommandExecutionResult.Completed(new { action = "delete", path, kind = "file" });
            }

            if (Directory.Exists(path))
            {
                Directory.Delete(path, recursive);
                return CommandExecutionResult.Completed(new { action = "delete", path, kind = "directory", recursive });
            }

            return CommandExecutionResult.Failed("Silinecek yol bulunamadi.");
        }
        catch (Exception ex)
        {
            return CommandExecutionResult.Failed($"Silme islemi basarisiz: {ex.Message}");
        }
    }

    private static CommandExecutionResult ExecuteFileUpload(JsonElement payload)
    {
        try
        {
            var path = ReadRequiredString(payload, "path");
            var base64 = ReadRequiredString(payload, "base64Content");
            var bytes = Convert.FromBase64String(base64);
            if (bytes.Length > MaxSmallFileBytes)
            {
                return CommandExecutionResult.Failed("Dosya cok buyuk. Kucuk dosya limiti 256 KB.");
            }

            var directory = Path.GetDirectoryName(path);
            if (!string.IsNullOrWhiteSpace(directory))
            {
                Directory.CreateDirectory(directory);
            }

            File.WriteAllBytes(path, bytes);
            return CommandExecutionResult.Completed(new { path, size = bytes.Length });
        }
        catch (Exception ex)
        {
            return CommandExecutionResult.Failed($"Dosya yukleme basarisiz: {ex.Message}");
        }
    }

    private static CommandExecutionResult ExecuteFileDownload(JsonElement payload)
    {
        try
        {
            var path = ReadRequiredString(payload, "path");
            if (!File.Exists(path))
            {
                return CommandExecutionResult.Failed("Dosya bulunamadi.");
            }

            var bytes = File.ReadAllBytes(path);
            if (bytes.Length > MaxSmallFileBytes)
            {
                return CommandExecutionResult.Failed("Dosya cok buyuk. Kucuk dosya limiti 256 KB.");
            }

            return CommandExecutionResult.Completed(new
            {
                path,
                fileName = Path.GetFileName(path),
                base64Content = Convert.ToBase64String(bytes),
                size = bytes.Length,
            });
        }
        catch (Exception ex)
        {
            return CommandExecutionResult.Failed($"Dosya indirme basarisiz: {ex.Message}");
        }
    }

    private async Task<CommandExecutionResult> ExecuteFileUploadFromR2Async(JsonElement payload, CancellationToken cancellationToken)
    {
        var path = ReadRequiredString(payload, "path");
        var objectKey = ReadRequiredString(payload, "objectKey");

        await _workerApiClient.DownloadAgentObjectToFileAsync(_settings, objectKey, path, cancellationToken).ConfigureAwait(false);
        var fileInfo = new FileInfo(path);

        try
        {
            await _workerApiClient.DeleteAgentObjectAsync(_settings, objectKey, cancellationToken).ConfigureAwait(false);
        }
        catch
        {
            // A failed cleanup should not fail the file import itself.
        }

        return CommandExecutionResult.Completed(new
        {
            path,
            objectKey,
            size = fileInfo.Exists ? fileInfo.Length : 0,
        });
    }

    private async Task<CommandExecutionResult> ExecuteFileDownloadToR2Async(JsonElement payload, CancellationToken cancellationToken)
    {
        var path = ReadRequiredString(payload, "path");
        var objectKey = ReadRequiredString(payload, "objectKey");
        if (!File.Exists(path))
        {
            return CommandExecutionResult.Failed("Dosya bulunamadi.");
        }

        var fileInfo = new FileInfo(path);
        var contentType = ResolveContentType(path);
        await _workerApiClient.UploadAgentObjectAsync(_settings, objectKey, path, contentType, cancellationToken).ConfigureAwait(false);

        return CommandExecutionResult.Completed(new
        {
            path,
            objectKey,
            fileName = fileInfo.Name,
            size = fileInfo.Length,
            contentType,
        });
    }

    private async Task<CommandExecutionResult> ExecuteScreenshotAsync(JsonElement payload, CancellationToken cancellationToken)
    {
        var screens = Screen.AllScreens;
        if (screens.Length == 0)
        {
            return CommandExecutionResult.Failed("Aktif ekran bulunamadi.");
        }

        var scope = ReadOptionalString(payload, "scope")?.Trim().ToLowerInvariant();
        var format = (ReadOptionalString(payload, "format")?.Trim().ToLowerInvariant()) switch
        {
            "png" => "png",
            "jpg" or "jpeg" or null or "" => "jpeg",
            var other => other!,
        };
        var quality = Math.Clamp(ReadOptionalInt(payload, "quality", 78), 25, 100);
        var maxWidth = Math.Max(0, ReadOptionalInt(payload, "maxWidth", 0));
        var maxHeight = Math.Max(0, ReadOptionalInt(payload, "maxHeight", 0));
        var includeCursor = ReadOptionalBool(payload, "includeCursor", true);

        var bounds = scope == "primary"
            ? (Screen.PrimaryScreen ?? screens[0]).Bounds
            : screens.Select(s => s.Bounds).Aggregate(Rectangle.Union);

        using var captureBitmap = new Bitmap(bounds.Width, bounds.Height, PixelFormat.Format32bppArgb);
        using (var graphics = Graphics.FromImage(captureBitmap))
        {
            graphics.CopyFromScreen(bounds.Location, Point.Empty, bounds.Size);
            if (includeCursor)
            {
                DrawCursorOverlay(graphics, bounds);
            }
        }

        using var bitmap = ResizeBitmapIfNeeded(captureBitmap, maxWidth, maxHeight);
        using var stream = new MemoryStream();
        string contentType;
        if (format == "png")
        {
            bitmap.Save(stream, ImageFormat.Png);
            contentType = "image/png";
        }
        else
        {
            var encoder = ImageCodecInfo.GetImageEncoders().First(codec => codec.FormatID == ImageFormat.Jpeg.Guid);
            using var encoderParameters = new EncoderParameters(1);
            encoderParameters.Param[0] = new EncoderParameter(System.Drawing.Imaging.Encoder.Quality, (long)Math.Min(quality, 95));
            bitmap.Save(stream, encoder, encoderParameters);
            contentType = "image/jpeg";
            format = "jpeg";
        }
        var bytes = stream.ToArray();
        var delivery = ReadOptionalString(payload, "delivery")?.Trim().ToLowerInvariant();
        var objectKey = ReadOptionalString(payload, "objectKey")?.Trim();

        if (delivery == "r2")
        {
            if (string.IsNullOrWhiteSpace(objectKey))
            {
                return CommandExecutionResult.Failed("R2 screenshot icin objectKey eksik.");
            }

            await _workerApiClient.UploadAgentObjectBytesAsync(
                _settings,
                objectKey,
                bytes,
                contentType,
                cancellationToken).ConfigureAwait(false);

            return CommandExecutionResult.Completed(new
            {
                delivery = "r2",
                objectKey,
                sizeBytes = bytes.Length,
                width = bitmap.Width,
                height = bitmap.Height,
                format,
                quality = format == "jpeg" ? (int?)quality : null,
                monitors = screens.Length,
                scope = scope ?? "all",
                includeCursor,
            });
        }

        return CommandExecutionResult.Completed(new
        {
            imageBase64 = Convert.ToBase64String(bytes),
            sizeBytes = bytes.Length,
            width = bitmap.Width,
            height = bitmap.Height,
            format,
            quality = format == "jpeg" ? (int?)quality : null,
            monitors = screens.Length,
            scope = scope ?? "all",
            includeCursor,
        });
    }

    private static void DrawCursorOverlay(Graphics graphics, Rectangle captureBounds)
    {
        try
        {
            var info = new CURSORINFO { cbSize = Marshal.SizeOf<CURSORINFO>() };
            if (!GetCursorInfo(ref info) || info.flags != CURSOR_SHOWING || info.hCursor == IntPtr.Zero)
            {
                return;
            }

            var iconInfoHandle = CopyIcon(info.hCursor);
            if (iconInfoHandle == IntPtr.Zero)
            {
                return;
            }

            try
            {
                if (!GetIconInfo(iconInfoHandle, out var iconInfo))
                {
                    return;
                }

                try
                {
                    var x = info.ptScreenPos.x - captureBounds.X - (int)iconInfo.xHotspot;
                    var y = info.ptScreenPos.y - captureBounds.Y - (int)iconInfo.yHotspot;
                    using var cursorIcon = Icon.FromHandle(iconInfoHandle);
                    graphics.DrawIcon(cursorIcon, x, y);
                }
                finally
                {
                    if (iconInfo.hbmMask != IntPtr.Zero) DeleteObject(iconInfo.hbmMask);
                    if (iconInfo.hbmColor != IntPtr.Zero) DeleteObject(iconInfo.hbmColor);
                }
            }
            finally
            {
                DestroyIcon(iconInfoHandle);
            }
        }
        catch
        {
            // Cursor overlay is best-effort — never break the screenshot.
        }
    }

    private const int CURSOR_SHOWING = 0x00000001;

    [StructLayout(LayoutKind.Sequential)]
    private struct POINT { public int x; public int y; }

    [StructLayout(LayoutKind.Sequential)]
    private struct CURSORINFO
    {
        public int cbSize;
        public int flags;
        public IntPtr hCursor;
        public POINT ptScreenPos;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct ICONINFO
    {
        public bool fIcon;
        public uint xHotspot;
        public uint yHotspot;
        public IntPtr hbmMask;
        public IntPtr hbmColor;
    }

    [DllImport("user32.dll")]
    private static extern bool GetCursorInfo(ref CURSORINFO pci);

    [DllImport("user32.dll")]
    private static extern IntPtr CopyIcon(IntPtr hIcon);

    [DllImport("user32.dll")]
    private static extern bool GetIconInfo(IntPtr hIcon, out ICONINFO piconinfo);

    [DllImport("user32.dll")]
    private static extern bool DestroyIcon(IntPtr hIcon);

    [DllImport("gdi32.dll")]
    private static extern bool DeleteObject(IntPtr hObject);

    private async Task<CommandExecutionResult> ExecuteCameraListAsync()
    {
        var devices = await _cameraCaptureService.ListDevicesAsync().ConfigureAwait(false);
        return CommandExecutionResult.Completed(new
        {
            cameras = devices.Select(device => new
            {
                id = device.Id,
                name = device.Name,
            }),
        });
    }

    private async Task<CommandExecutionResult> ExecuteCameraSnapshotAsync(JsonElement payload, CancellationToken cancellationToken)
    {
        var request = ReadCameraCaptureRequest(payload);
        var frame = await _cameraCaptureService.CaptureSnapshotAsync(request).ConfigureAwait(false);
        return CommandExecutionResult.Completed(
            await BuildCameraFramePayloadAsync(frame, payload, liveMode: null, cancellationToken).ConfigureAwait(false));
    }

    private async Task<CommandExecutionResult> ExecuteCameraLiveStartAsync(JsonElement payload)
    {
        var request = ReadCameraCaptureRequest(payload);
        var session = await _cameraCaptureService.StartLiveAsync(request).ConfigureAwait(false);
        return CommandExecutionResult.Completed(new
        {
            cameraId = session.CameraId,
            cameraName = session.CameraName,
            liveMode = session.LiveMode.ToString().ToLowerInvariant(),
            sessionOpen = session.SessionOpen,
        });
    }

    private async Task<CommandExecutionResult> ExecuteCameraLiveFrameAsync(JsonElement payload, CancellationToken cancellationToken)
    {
        var request = ReadCameraCaptureRequest(payload);
        var frame = await _cameraCaptureService.CaptureLiveFrameAsync(request).ConfigureAwait(false);
        var liveMode = request.LiveMode.ToString().ToLowerInvariant();
        return CommandExecutionResult.Completed(
            await BuildCameraFramePayloadAsync(frame, payload, liveMode, cancellationToken).ConfigureAwait(false));
    }

    private async Task<object> BuildCameraFramePayloadAsync(
        CameraCaptureService.CameraFrameResult frame,
        JsonElement payload,
        string? liveMode,
        CancellationToken cancellationToken)
    {
        var delivery = ReadOptionalString(payload, "delivery")?.Trim().ToLowerInvariant();
        var objectKey = ReadOptionalString(payload, "objectKey")?.Trim();

        if (delivery == "r2")
        {
            if (string.IsNullOrWhiteSpace(objectKey))
            {
                throw new InvalidOperationException("R2 kamera karesi icin objectKey eksik.");
            }

            await _workerApiClient.UploadAgentObjectBytesAsync(
                _settings,
                objectKey,
                frame.Bytes,
                "image/jpeg",
                cancellationToken).ConfigureAwait(false);

            return new
            {
                delivery = "r2",
                objectKey,
                cameraId = frame.CameraId,
                cameraName = frame.CameraName,
                sizeBytes = frame.Bytes.Length,
                width = frame.Width,
                height = frame.Height,
                format = "jpeg",
                liveMode,
            };
        }

        return new
        {
            cameraId = frame.CameraId,
            cameraName = frame.CameraName,
            imageBase64 = Convert.ToBase64String(frame.Bytes),
            sizeBytes = frame.Bytes.Length,
            width = frame.Width,
            height = frame.Height,
            format = "jpeg",
            liveMode,
        };
    }

    private async Task<CommandExecutionResult> ExecuteCameraLiveStopAsync()
    {
        await _cameraCaptureService.StopLiveAsync().ConfigureAwait(false);
        return CommandExecutionResult.Completed();
    }

    private static CommandExecutionResult ExecuteMouseInput(JsonElement payload)
    {
        var action = ReadRequiredString(payload, "action");
        switch (action)
        {
            case "move-relative":
            {
                var dx = ReadOptionalInt(payload, "dx", 0);
                var dy = ReadOptionalInt(payload, "dy", 0);
                var current = Cursor.Position;
                NativeMethods.SetCursorPos(current.X + dx, current.Y + dy);
                return CommandExecutionResult.Completed(new { action, x = current.X + dx, y = current.Y + dy });
            }
            case "move-absolute":
            {
                var x = ReadRequiredInt(payload, "x");
                var y = ReadRequiredInt(payload, "y");
                NativeMethods.SetCursorPos(x, y);
                return CommandExecutionResult.Completed(new { action, x, y });
            }
            case "move-normalized":
            {
                var xRatio = Math.Clamp(ReadOptionalDouble(payload, "xRatio", 0.5d), 0d, 1d);
                var yRatio = Math.Clamp(ReadOptionalDouble(payload, "yRatio", 0.5d), 0d, 1d);
                var screen = Screen.PrimaryScreen;
                if (screen is null)
                {
                    return CommandExecutionResult.Failed("Aktif ekran bulunamadi.");
                }

                var bounds = screen.Bounds;
                var x = bounds.Left + (int)Math.Round((bounds.Width - 1) * xRatio);
                var y = bounds.Top + (int)Math.Round((bounds.Height - 1) * yRatio);
                NativeMethods.SetCursorPos(x, y);
                return CommandExecutionResult.Completed(new { action, x, y, xRatio, yRatio });
            }
            case "left-click":
                NativeMethods.mouse_event(NativeMethods.MOUSEEVENTF_LEFTDOWN, 0, 0, 0, 0);
                NativeMethods.mouse_event(NativeMethods.MOUSEEVENTF_LEFTUP, 0, 0, 0, 0);
                return CommandExecutionResult.Completed(new { action });
            case "left-down":
                NativeMethods.mouse_event(NativeMethods.MOUSEEVENTF_LEFTDOWN, 0, 0, 0, 0);
                return CommandExecutionResult.Completed(new { action });
            case "left-up":
                NativeMethods.mouse_event(NativeMethods.MOUSEEVENTF_LEFTUP, 0, 0, 0, 0);
                return CommandExecutionResult.Completed(new { action });
            case "right-click":
                NativeMethods.mouse_event(NativeMethods.MOUSEEVENTF_RIGHTDOWN, 0, 0, 0, 0);
                NativeMethods.mouse_event(NativeMethods.MOUSEEVENTF_RIGHTUP, 0, 0, 0, 0);
                return CommandExecutionResult.Completed(new { action });
            case "right-down":
                NativeMethods.mouse_event(NativeMethods.MOUSEEVENTF_RIGHTDOWN, 0, 0, 0, 0);
                return CommandExecutionResult.Completed(new { action });
            case "right-up":
                NativeMethods.mouse_event(NativeMethods.MOUSEEVENTF_RIGHTUP, 0, 0, 0, 0);
                return CommandExecutionResult.Completed(new { action });
            case "middle-click":
                NativeMethods.mouse_event(NativeMethods.MOUSEEVENTF_MIDDLEDOWN, 0, 0, 0, 0);
                NativeMethods.mouse_event(NativeMethods.MOUSEEVENTF_MIDDLEUP, 0, 0, 0, 0);
                return CommandExecutionResult.Completed(new { action });
            case "scroll":
            {
                var delta = ReadOptionalInt(payload, "delta", 120);
                NativeMethods.mouse_event(NativeMethods.MOUSEEVENTF_WHEEL, 0, 0, unchecked((uint)delta), 0);
                return CommandExecutionResult.Completed(new { action, delta });
            }
            default:
                return CommandExecutionResult.Failed("input-mouse.action gecersiz.");
        }
    }

    private async Task<CommandExecutionResult> ExecuteKeyboardInputAsync(JsonElement payload)
    {
        var text = ReadOptionalString(payload, "text");
        if (string.IsNullOrWhiteSpace(text))
        {
            return CommandExecutionResult.Failed("input-keyboard.text gerekli.");
        }
        var mode = ReadOptionalString(payload, "mode")?.ToLowerInvariant() ?? "sendkeys";

        return await InvokeOnUiThreadAsync(() =>
        {
            if (mode == "unicode")
            {
                try
                {
                    SendUnicodeText(text);
                    return CommandExecutionResult.Completed(new { length = text.Length, mode });
                }
                catch (Exception exception)
                {
                    try
                    {
                        SendTextViaClipboardPaste(text);
                        return CommandExecutionResult.Completed(new
                        {
                            length = text.Length,
                            mode = "clipboard-paste",
                            fallbackFrom = "unicode-sendinput",
                            warning = exception.Message,
                        });
                    }
                    catch (Exception fallbackException)
                    {
                        return CommandExecutionResult.Failed(
                            "Unicode metin SendInput ile yazilamadi ve clipboard fallback de basarisiz oldu.",
                            new
                            {
                                mode,
                                primaryError = exception.Message,
                                fallbackError = fallbackException.Message,
                            });
                    }
                }
            }
            else
            {
                try
                {
                    SendKeys.SendWait(text);
                }
                catch (Exception exception)
                {
                    return CommandExecutionResult.Failed("SendKeys ile metin yazilamadi.", new { mode, error = exception.Message });
                }
            }
            return CommandExecutionResult.Completed(new { length = text.Length, mode });
        });
    }

    private static void SendUnicodeText(string text)
    {
        if (text.Length == 0)
        {
            return;
        }

        for (var offset = 0; offset < text.Length; offset += UnicodeInputChunkSize)
        {
            var chunkLength = Math.Min(UnicodeInputChunkSize, text.Length - offset);
            var inputs = new List<NativeMethods.INPUT>(chunkLength * 2);
            for (var index = offset; index < offset + chunkLength; index++)
            {
                var scanCode = (ushort)text[index];
                inputs.Add(new NativeMethods.INPUT
                {
                    type = NativeMethods.INPUT_KEYBOARD,
                    U = new NativeMethods.InputUnion
                    {
                        ki = new NativeMethods.KEYBDINPUT
                        {
                            wVk = 0,
                            wScan = scanCode,
                            dwFlags = NativeMethods.KEYEVENTF_UNICODE,
                        },
                    },
                });
                inputs.Add(new NativeMethods.INPUT
                {
                    type = NativeMethods.INPUT_KEYBOARD,
                    U = new NativeMethods.InputUnion
                    {
                        ki = new NativeMethods.KEYBDINPUT
                        {
                            wVk = 0,
                            wScan = scanCode,
                            dwFlags = NativeMethods.KEYEVENTF_UNICODE | NativeMethods.KEYEVENTF_KEYUP,
                        },
                    },
                });
            }

            var sent = NativeMethods.SendInput((uint)inputs.Count, inputs.ToArray(), Marshal.SizeOf<NativeMethods.INPUT>());
            if (sent != inputs.Count)
            {
                throw new Win32Exception(Marshal.GetLastWin32Error(), $"Unicode metin SendInput ile yazilamadi. Gonderilen input: {sent}/{inputs.Count}.");
            }
        }
    }

    private static void SendTextViaClipboardPaste(string text)
    {
        IDataObject? previousClipboard = null;
        try
        {
            previousClipboard = Clipboard.GetDataObject();
        }
        catch
        {
            previousClipboard = null;
        }

        SetClipboardWithRetry(() => Clipboard.SetText(text, TextDataFormat.UnicodeText));
        Thread.Sleep(60);

        try
        {
            SendKeys.SendWait("^v");
        }
        catch
        {
            SendCtrlVWithLegacyKeys();
        }

        Thread.Sleep(200);
        if (previousClipboard is not null)
        {
            try
            {
                SetClipboardWithRetry(() => Clipboard.SetDataObject(previousClipboard, true));
            }
            catch
            {
                // Best-effort restore; the paste itself is more important than preserving clipboard in this fallback.
            }
        }
    }

    private static void SetClipboardWithRetry(Action action)
    {
        Exception? lastException = null;
        for (var attempt = 0; attempt < 5; attempt++)
        {
            try
            {
                action();
                return;
            }
            catch (Exception exception) when (exception is ExternalException or ThreadStateException)
            {
                lastException = exception;
                Thread.Sleep(50 + attempt * 40);
            }
        }

        throw lastException ?? new InvalidOperationException("Clipboard yazilamadi.");
    }

    private static void SendCtrlVWithLegacyKeys()
    {
        NativeMethods.keybd_event((byte)Keys.ControlKey, 0, 0, nint.Zero);
        NativeMethods.keybd_event((byte)Keys.V, 0, 0, nint.Zero);
        NativeMethods.keybd_event((byte)Keys.V, 0, NativeMethods.KEYEVENTF_KEYUP, nint.Zero);
        NativeMethods.keybd_event((byte)Keys.ControlKey, 0, NativeMethods.KEYEVENTF_KEYUP, nint.Zero);
    }

    private async Task<CommandExecutionResult> ExecuteMacroAsync(JsonElement payload, CancellationToken cancellationToken)
    {
        if (!payload.TryGetProperty("applications", out var applications) || applications.ValueKind != JsonValueKind.Array)
        {
            return CommandExecutionResult.Failed("macro-run.applications dizisi gerekli.");
        }

        var launched = new List<object>();
        var failed = new List<object>();
        foreach (var application in applications.EnumerateArray())
        {
            cancellationToken.ThrowIfCancellationRequested();

            var path = ReadRequiredString(application, "path");
            var arguments = ReadOptionalString(application, "arguments");

            try
            {
                var launch = LaunchApplication(path, arguments);
                launched.Add(new
                {
                    path,
                    requestedArguments = arguments,
                    launchedAs = launch.FileName,
                    launchedArguments = launch.Arguments,
                });
            }
            catch (Exception exception)
            {
                failed.Add(new
                {
                    path,
                    requestedArguments = arguments,
                    error = exception.Message,
                });
            }
        }

        if (failed.Count > 0)
        {
            return CommandExecutionResult.Failed("Bazi uygulamalar acilamadi.", new { launched, failed });
        }

        return CommandExecutionResult.Completed(new { launched });
    }

    private static ProcessStartInfo LaunchShortcut(string shortcutType, string target, string? arguments)
    {
        var launchTarget = ResolveShortcutLaunchTarget(shortcutType, target, arguments);
        Process.Start(launchTarget);
        return launchTarget;
    }

    private static ProcessStartInfo LaunchApplication(string requestedPath, string? arguments)
    {
        var launchTarget = ResolveLaunchTarget(requestedPath, arguments);
        Process.Start(launchTarget);
        return launchTarget;
    }

    private static ProcessStartInfo ResolveShortcutLaunchTarget(string shortcutType, string target, string? arguments)
    {
        return shortcutType switch
        {
            "application" => ResolveLaunchTarget(target, arguments),
            "store-app" => CreateShellStartInfo("explorer.exe", QuoteArgument(NormalizeAppsFolderTarget(target))),
            "folder" => CreateShellStartInfo("explorer.exe", QuoteArgument(NormalizeFolderTarget(target))),
            "url" => CreateShellStartInfo(IsUrl(target, out var url) ? url : target, null),
            "cmd" => CreateConsoleStartInfo("cmd.exe", $"/K {target}"),
            "powershell" => CreateConsoleStartInfo("powershell.exe", $"-NoExit -EncodedCommand {EncodePowerShellCommand(target)}"),
            "run" => CreateShellStartInfo(target, arguments),
            "hotkey" => throw new InvalidOperationException("Hotkey kisayollari farkli bir akista calistirilir."),
            _ => throw new InvalidOperationException("Kisayol tipi desteklenmiyor."),
        };
    }

    private static ProcessStartInfo ResolveLaunchTarget(string requestedPath, string? arguments)
    {
        if (string.IsNullOrWhiteSpace(requestedPath))
        {
            throw new InvalidOperationException("Uygulama yolu bos olamaz.");
        }

        var normalized = requestedPath.Trim();
        if (normalized.StartsWith("shell:AppsFolder", StringComparison.OrdinalIgnoreCase))
        {
            return CreateShellStartInfo("explorer.exe", QuoteArgument(NormalizeAppsFolderTarget(normalized)));
        }

        if (File.Exists(normalized) || normalized.Contains(Path.DirectorySeparatorChar) || normalized.Contains(Path.AltDirectorySeparatorChar))
        {
            return CreateShellStartInfo(normalized, arguments);
        }

        var alias = Path.GetFileNameWithoutExtension(normalized).ToLowerInvariant();
        return alias switch
        {
            "chrome" or "google-chrome" => ResolveChrome(arguments),
            "opera" => ResolveOpera(arguments),
            "spotify" => ResolveSpotify(arguments),
            "discord" => ResolveDiscord(arguments),
            // Ciplak isim App Paths/PATH'te bulunursa tam yolu kullan (daha guvenilir + dogru calisma dizini).
            _ => CreateShellStartInfo(TryResolveExecutable(normalized, out var resolvedPath) ? resolvedPath : normalized, arguments),
        };
    }

    private static ProcessStartInfo ResolveChrome(string? arguments)
    {
        var candidates = new[]
        {
            Path.Combine(ProgramFiles, "Google", "Chrome", "Application", "chrome.exe"),
            Path.Combine(ProgramFilesX86, "Google", "Chrome", "Application", "chrome.exe"),
            Path.Combine(LocalAppData, "Google", "Chrome", "Application", "chrome.exe"),
        };

        var chromePath = candidates.FirstOrDefault(File.Exists);
        return CreateShellStartInfo(chromePath ?? "chrome", arguments);
    }

    private static ProcessStartInfo ResolveSpotify(string? arguments)
    {
        var candidates = new[]
        {
            Path.Combine(AppData, "Spotify", "Spotify.exe"),
            Path.Combine(LocalAppData, "Microsoft", "WindowsApps", "Spotify.exe"),
        };

        var spotifyPath = candidates.FirstOrDefault(File.Exists);
        if (!string.IsNullOrWhiteSpace(spotifyPath))
        {
            return CreateShellStartInfo(spotifyPath, arguments);
        }

        return CreateShellStartInfo("spotify:", arguments);
    }

    private static ProcessStartInfo ResolveOpera(string? arguments)
    {
        var candidates = new[]
        {
            Path.Combine(LocalAppData, "Programs", "Opera", "launcher.exe"),
            Path.Combine(LocalAppData, "Programs", "Opera", "opera.exe"),
            Path.Combine(LocalAppData, "Programs", "Opera GX", "launcher.exe"),
            Path.Combine(LocalAppData, "Programs", "Opera GX", "opera.exe"),
            Path.Combine(LocalAppData, "Programs", "Opera GX Stable", "launcher.exe"),
            Path.Combine(LocalAppData, "Programs", "Opera GX Stable", "opera.exe"),
            Path.Combine(ProgramFiles, "Opera", "launcher.exe"),
            Path.Combine(ProgramFiles, "Opera", "opera.exe"),
            Path.Combine(ProgramFilesX86, "Opera", "launcher.exe"),
            Path.Combine(ProgramFilesX86, "Opera", "opera.exe"),
            Path.Combine(ProgramFiles, "Opera GX", "launcher.exe"),
            Path.Combine(ProgramFiles, "Opera GX", "opera.exe"),
            Path.Combine(ProgramFilesX86, "Opera GX", "launcher.exe"),
            Path.Combine(ProgramFilesX86, "Opera GX", "opera.exe"),
        };

        var operaPath = candidates.FirstOrDefault(File.Exists)
            ?? FindExecutableInAppDirectories(
                new[]
                {
                    Path.Combine(LocalAppData, "Programs"),
                    ProgramFiles,
                    ProgramFilesX86,
                },
                new[] { "Opera*", "Opera GX*" },
                new[] { "launcher.exe", "opera.exe" });

        return CreateShellStartInfo(operaPath ?? "opera", arguments);
    }

    private static string NormalizeShortcutType(string requestedType, string target)
    {
        var normalized = requestedType.Trim().ToLowerInvariant();
        return normalized switch
        {
            "application" or "app" or "shortcut" => "application",
            "store-app" or "uwp" or "start-app" or "installed-app" => "store-app",
            "folder" or "directory" => "folder",
            "url" or "link" or "browser" => "url",
            "cmd" or "command" => "cmd",
            "powershell" or "pwsh" => "powershell",
            "run" or "shell" => "run",
            "hotkey" or "keyboard" => "hotkey",
            "auto" => DetectShortcutType(target),
            _ => DetectShortcutType(target),
        };
    }

    private static bool IsUrl(string target, out string normalizedUrl)
    {
        normalizedUrl = target.Trim();
        if (string.IsNullOrWhiteSpace(normalizedUrl)) return false;

        // .NET also parses drive/UNC paths as absolute file URIs. They are local launch targets.
        if (Regex.IsMatch(normalizedUrl, @"^[a-zA-Z]:[\\/]") || normalizedUrl.StartsWith(@"\\")) return false;

        if (Uri.TryCreate(normalizedUrl, UriKind.Absolute, out _))
        {
            return true;
        }

        if (Regex.IsMatch(normalizedUrl, @"^([a-zA-Z0-9-]+\.)+[a-zA-Z]{2,}(/.*)?$"))
        {
            normalizedUrl = "http://" + normalizedUrl;
            return true;
        }

        return false;
    }

    private static string DetectShortcutType(string target)
    {
        if (string.IsNullOrWhiteSpace(target))
        {
            return "application";
        }

        var trimmed = target.Trim();
        if (trimmed.StartsWith("shell:AppsFolder", StringComparison.OrdinalIgnoreCase))
        {
            return "store-app";
        }

        if (Directory.Exists(trimmed))
        {
            return "folder";
        }

        if (Path.IsPathRooted(trimmed) && !trimmed.StartsWith("file:", StringComparison.OrdinalIgnoreCase))
        {
            return "application";
        }

        var extension = Path.GetExtension(trimmed).ToLowerInvariant();
        if (extension is ".lnk" or ".exe" or ".bat" or ".cmd")
        {
            return "application";
        }

        if (IsUrl(trimmed, out _))
        {
            return "url";
        }

        return "application";
    }

    private static string BuildShortcutDisplayName(string shortcutType, string target)
    {
        if (string.IsNullOrWhiteSpace(target))
        {
            return "Kisayol";
        }

        return shortcutType switch
        {
            "application" => BuildApplicationDisplayName(target),
            "store-app" => BuildStoreAppDisplayName(target),
            "folder" => BuildFolderDisplayName(target),
            "url" => BuildUrlDisplayName(target),
            "cmd" => "CMD komutu",
            "powershell" => "PowerShell komutu",
            "run" => "Calistir komutu",
            "hotkey" => "Tus kombinasyonu",
            _ => "Kisayol",
        } switch
        {
            { Length: > 0 } name => name,
            _ => target.Trim(),
        };
    }

    private static string BuildApplicationDisplayName(string target)
    {
        var alias = Path.GetFileNameWithoutExtension(target.Trim());
        if (string.IsNullOrWhiteSpace(alias))
        {
            return "Uygulama";
        }

        return alias switch
        {
            "chrome" => "Chrome",
            "google-chrome" => "Chrome",
            "opera" => "Opera",
            "spotify" => "Spotify",
            "discord" => "Discord",
            _ => alias,
        };
    }

    private static string BuildStoreAppDisplayName(string target)
    {
        var normalized = NormalizeAppsFolderTarget(target);
        var appId = normalized.StartsWith("shell:AppsFolder\\", StringComparison.OrdinalIgnoreCase)
            ? normalized["shell:AppsFolder\\".Length..]
            : normalized;
        if (string.IsNullOrWhiteSpace(appId))
        {
            return "Windows uygulamasi";
        }

        var name = appId.Split('!', StringSplitOptions.RemoveEmptyEntries).LastOrDefault()
            ?? appId.Split('\\', StringSplitOptions.RemoveEmptyEntries).LastOrDefault()
            ?? appId;
        return name.Trim();
    }

    private static IEnumerable<InstalledApplicationEntry> EnumerateStartMenuShortcuts()
    {
        var roots = new[]
        {
            Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.CommonStartMenu), "Programs"),
            Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.StartMenu), "Programs"),
        };

        foreach (var root in roots.Where(Directory.Exists))
        {
            IEnumerable<string> shortcuts;
            try
            {
                shortcuts = Directory.EnumerateFiles(root, "*.lnk", SearchOption.AllDirectories);
            }
            catch
            {
                continue;
            }

            foreach (var shortcut in shortcuts)
            {
                var name = Path.GetFileNameWithoutExtension(shortcut).Trim();
                if (string.IsNullOrWhiteSpace(name))
                {
                    continue;
                }

                yield return new InstalledApplicationEntry(
                    Id: shortcut,
                    Name: name,
                    Target: shortcut,
                    ShortcutType: "application",
                    Source: "start-menu",
                    IconBase64: null);
            }
        }
    }

    private static async Task<IEnumerable<InstalledApplicationEntry>> EnumerateStartAppsAsync(CancellationToken cancellationToken)
    {
        const string script = "$ErrorActionPreference='SilentlyContinue'; Get-StartApps | Select-Object Name,AppID | ConvertTo-Json -Compress";
        var output = await RunPowerShellJsonAsync(script, cancellationToken).ConfigureAwait(false);
        if (string.IsNullOrWhiteSpace(output))
        {
            return Array.Empty<InstalledApplicationEntry>();
        }

        var applications = new List<InstalledApplicationEntry>();
        try
        {
            using var document = JsonDocument.Parse(output);
            var root = document.RootElement;
            if (root.ValueKind == JsonValueKind.Array)
            {
                foreach (var item in root.EnumerateArray())
                {
                    AddStartApp(applications, item);
                }
            }
            else if (root.ValueKind == JsonValueKind.Object)
            {
                AddStartApp(applications, root);
            }
        }
        catch (JsonException)
        {
            // Ignore parse errors on bad PowerShell output
        }

        return applications;
    }

    private static void AddStartApp(List<InstalledApplicationEntry> applications, JsonElement item)
    {
        var name = item.TryGetProperty("Name", out var nameElement) ? nameElement.GetString()?.Trim() : null;
        var appId = item.TryGetProperty("AppID", out var appIdElement) ? appIdElement.GetString()?.Trim() : null;
        if (string.IsNullOrWhiteSpace(name) || string.IsNullOrWhiteSpace(appId))
        {
            return;
        }

        applications.Add(new InstalledApplicationEntry(
            Id: appId,
            Name: name,
            Target: BuildAppsFolderTarget(appId),
            ShortcutType: "store-app",
            Source: "start-apps",
            IconBase64: null));
    }

    private static async Task<string> RunPowerShellJsonAsync(string script, CancellationToken cancellationToken)
    {
        using var timeoutCts = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
        timeoutCts.CancelAfter(TimeSpan.FromSeconds(12));

        using var process = new Process
        {
            StartInfo = new ProcessStartInfo
            {
                FileName = "powershell.exe",
                UseShellExecute = false,
                RedirectStandardOutput = true,
                RedirectStandardError = true,
                CreateNoWindow = true,
                WindowStyle = ProcessWindowStyle.Hidden,
            },
        };
        process.StartInfo.ArgumentList.Add("-NoProfile");
        process.StartInfo.ArgumentList.Add("-NonInteractive");
        process.StartInfo.ArgumentList.Add("-ExecutionPolicy");
        process.StartInfo.ArgumentList.Add("Bypass");
        process.StartInfo.ArgumentList.Add("-Command");
        process.StartInfo.ArgumentList.Add(script);

        process.Start();
        var outputTask = process.StandardOutput.ReadToEndAsync(timeoutCts.Token);
        var errorTask = process.StandardError.ReadToEndAsync(timeoutCts.Token);

        try
        {
            await process.WaitForExitAsync(timeoutCts.Token).ConfigureAwait(false);
        }
        catch
        {
            try
            {
                if (!process.HasExited)
                {
                    process.Kill(entireProcessTree: true);
                }
            }
            catch
            {
                // Best effort cleanup.
            }

            throw;
        }

        var output = await outputTask.ConfigureAwait(false);
        var error = await errorTask.ConfigureAwait(false);
        if (process.ExitCode != 0)
        {
            AppLogger.Warn("Command", $"Get-StartApps okunamadi: {error.Trim()}");
            return string.Empty;
        }

        return output.Trim();
    }

    private static bool MatchesInstalledAppQuery(InstalledApplicationEntry app, string query)
    {
        if (string.IsNullOrWhiteSpace(query))
        {
            return true;
        }

        return app.Name.Contains(query, StringComparison.OrdinalIgnoreCase)
            || app.Target.Contains(query, StringComparison.OrdinalIgnoreCase)
            || app.Id.Contains(query, StringComparison.OrdinalIgnoreCase)
            || app.Source.Contains(query, StringComparison.OrdinalIgnoreCase)
            || (!string.IsNullOrWhiteSpace(app.Publisher) && app.Publisher.Contains(query, StringComparison.OrdinalIgnoreCase));
    }

    private static string BuildUrlDisplayName(string target)
    {
        var trimmed = target.Trim();
        if (!trimmed.StartsWith("http://", StringComparison.OrdinalIgnoreCase) &&
            !trimmed.StartsWith("https://", StringComparison.OrdinalIgnoreCase))
        {
            trimmed = "http://" + trimmed;
        }

        if (Uri.TryCreate(trimmed, UriKind.Absolute, out var uri))
        {
            if (!string.IsNullOrWhiteSpace(uri.Host))
            {
                return uri.Host.StartsWith("www.", StringComparison.OrdinalIgnoreCase)
                    ? uri.Host["www.".Length..]
                    : uri.Host;
            }

            return uri.Scheme;
        }

        return "Link";
    }

    private static async Task<WebsiteMetadata> FetchWebsiteMetadataAsync(string target, CancellationToken cancellationToken)
    {
        var trimmed = target.Trim();
        if (!trimmed.StartsWith("http://", StringComparison.OrdinalIgnoreCase) &&
            !trimmed.StartsWith("https://", StringComparison.OrdinalIgnoreCase))
        {
            trimmed = "http://" + trimmed;
        }

        if (!Uri.TryCreate(trimmed, UriKind.Absolute, out var uri))
        {
            return new WebsiteMetadata(null, null);
        }

        if (!uri.Scheme.Equals(Uri.UriSchemeHttp, StringComparison.OrdinalIgnoreCase) &&
            !uri.Scheme.Equals(Uri.UriSchemeHttps, StringComparison.OrdinalIgnoreCase))
        {
            return new WebsiteMetadata(null, null);
        }

        try
        {
            using var request = new HttpRequestMessage(HttpMethod.Get, uri);
            using var response = await MetadataHttpClient.SendAsync(request, HttpCompletionOption.ResponseHeadersRead, cancellationToken).ConfigureAwait(false);
            if (!response.IsSuccessStatusCode)
            {
                var fallbackIcon = await DownloadWebsiteIconAsync(uri, "/favicon.ico", cancellationToken).ConfigureAwait(false);
                return new WebsiteMetadata(BuildUrlDisplayName(target), fallbackIcon);
            }

            var mediaType = response.Content.Headers.ContentType?.MediaType ?? string.Empty;
            if (!mediaType.Contains("html", StringComparison.OrdinalIgnoreCase))
            {
                return new WebsiteMetadata(BuildUrlDisplayName(target), null);
            }

            var html = await response.Content.ReadAsStringAsync(cancellationToken).ConfigureAwait(false);
            var title = ExtractWebsiteTitle(html) ?? BuildUrlDisplayName(target);
            var iconCandidate = ExtractWebsiteImageUrl(html)
                ?? ExtractWebsiteIconUrl(html)
                ?? "/favicon.ico";
            var iconBase64 = await DownloadWebsiteIconAsync(uri, iconCandidate, cancellationToken).ConfigureAwait(false);
            return new WebsiteMetadata(title, iconBase64);
        }
        catch
        {
            return new WebsiteMetadata(BuildUrlDisplayName(target), null);
        }
    }

    private static string? ExtractWebsiteTitle(string html)
    {
        var preferred = ExtractMetaContent(html, "og:title")
            ?? ExtractMetaContent(html, "twitter:title");
        if (!string.IsNullOrWhiteSpace(preferred))
        {
            return preferred;
        }

        var match = HtmlTitleRegex.Match(html);
        if (!match.Success)
        {
            return null;
        }

        return NormalizeHtmlText(match.Groups["value"].Value);
    }

    private static string? ExtractWebsiteImageUrl(string html)
    {
        return ExtractMetaContent(html, "og:image")
            ?? ExtractMetaContent(html, "twitter:image");
    }

    private static string? ExtractWebsiteIconUrl(string html)
    {
        foreach (Match match in HtmlTagRegex.Matches(html))
        {
            if (!string.Equals(match.Groups["name"].Value, "link", StringComparison.OrdinalIgnoreCase))
            {
                continue;
            }

            var rel = ExtractHtmlAttribute(match.Value, "rel");
            if (string.IsNullOrWhiteSpace(rel) || !rel.Contains("icon", StringComparison.OrdinalIgnoreCase))
            {
                continue;
            }

            var href = ExtractHtmlAttribute(match.Value, "href");
            if (!string.IsNullOrWhiteSpace(href))
            {
                return WebUtility.HtmlDecode(href.Trim());
            }
        }

        return null;
    }

    private static string? ExtractMetaContent(string html, string metadataName)
    {
        foreach (Match match in HtmlTagRegex.Matches(html))
        {
            if (!string.Equals(match.Groups["name"].Value, "meta", StringComparison.OrdinalIgnoreCase))
            {
                continue;
            }

            var propertyName = ExtractHtmlAttribute(match.Value, "property")
                ?? ExtractHtmlAttribute(match.Value, "name");
            if (!string.Equals(propertyName, metadataName, StringComparison.OrdinalIgnoreCase))
            {
                continue;
            }

            var content = ExtractHtmlAttribute(match.Value, "content");
            if (!string.IsNullOrWhiteSpace(content))
            {
                return NormalizeHtmlText(content);
            }
        }

        return null;
    }

    private static string? ExtractHtmlAttribute(string tag, string attributeName)
    {
        foreach (Match match in HtmlAttributeRegex.Matches(tag))
        {
            if (!string.Equals(match.Groups["name"].Value, attributeName, StringComparison.OrdinalIgnoreCase))
            {
                continue;
            }

            var value = match.Groups["value1"].Value;
            if (string.IsNullOrEmpty(value))
            {
                value = match.Groups["value2"].Value;
            }
            if (string.IsNullOrEmpty(value))
            {
                value = match.Groups["value3"].Value;
            }

            return WebUtility.HtmlDecode(value);
        }

        return null;
    }

    private static string NormalizeHtmlText(string value)
    {
        return Regex.Replace(WebUtility.HtmlDecode(value), "\\s+", " ").Trim();
    }

    private static async Task<string?> DownloadWebsiteIconAsync(Uri pageUri, string? iconCandidate, CancellationToken cancellationToken)
    {
        if (string.IsNullOrWhiteSpace(iconCandidate))
        {
            return null;
        }

        if (!Uri.TryCreate(pageUri, iconCandidate, out var iconUri))
        {
            return null;
        }

        try
        {
            using var response = await MetadataHttpClient.GetAsync(iconUri, HttpCompletionOption.ResponseHeadersRead, cancellationToken).ConfigureAwait(false);
            if (!response.IsSuccessStatusCode)
            {
                return null;
            }

            var contentLength = response.Content.Headers.ContentLength ?? 0;
            if (contentLength > 1_500_000)
            {
                return null;
            }

            var bytes = await response.Content.ReadAsByteArrayAsync(cancellationToken).ConfigureAwait(false);
            if (bytes.Length == 0 || bytes.Length > 1_500_000)
            {
                return null;
            }

            return ConvertWebsiteImageToBase64(bytes, response.Content.Headers.ContentType?.MediaType);
        }
        catch
        {
            return null;
        }
    }

    private static string? ConvertWebsiteImageToBase64(byte[] bytes, string? mediaType)
    {
        try
        {
            using var stream = new MemoryStream(bytes);
            if ((mediaType?.Contains("icon", StringComparison.OrdinalIgnoreCase) ?? false) || LooksLikeIcon(bytes))
            {
                using var icon = new Icon(stream);
                using var iconBitmap = icon.ToBitmap();
                return ConvertBitmapToBase64(iconBitmap, ShortcutIconPixels, ShortcutIconPixels);
            }

            using var bitmap = new Bitmap(stream);
            return ConvertBitmapToBase64(bitmap, ShortcutIconPixels, ShortcutIconPixels);
        }
        catch
        {
            return null;
        }
    }

    private static string? ConvertBitmapToBase64(Bitmap bitmap, int width, int height)
    {
        try
        {
            using var resizedBitmap = ResizeBitmapIfNeeded(bitmap, width, height);
            using var outputStream = new MemoryStream();
            resizedBitmap.Save(outputStream, ImageFormat.Png);
            return Convert.ToBase64String(outputStream.ToArray());
        }
        catch
        {
            return null;
        }
    }

    private static bool LooksLikeIcon(byte[] bytes)
    {
        return bytes.Length >= 4 &&
               bytes[0] == 0 &&
               bytes[1] == 0 &&
               bytes[2] == 1 &&
               bytes[3] == 0;
    }

    private static string BuildFolderDisplayName(string target)
    {
        var normalized = NormalizeFolderTarget(target);
        if (IsDriveRootPath(normalized))
        {
            return Path.GetPathRoot(normalized)?.TrimEnd(Path.DirectorySeparatorChar) ?? normalized;
        }

        return Path.GetFileName(Path.TrimEndingDirectorySeparator(normalized)).Trim();
    }

    private static string? ResolveShortcutIconBase64(string shortcutType, string target)
    {
        if (shortcutType == "folder")
        {
            return TryGetShellIconBase64(NormalizeFolderTarget(target), isDirectory: true);
        }

        if (shortcutType == "hotkey" || shortcutType == "store-app" || shortcutType != "application")
        {
            return null;
        }

        var iconPath = ResolveShortcutIconPath(target);
        if (string.IsNullOrWhiteSpace(iconPath))
        {
            return null;
        }

        return ProcessIconCache.GetOrAdd($"shortcut|{iconPath}", _ =>
        {
            return TryGetExecutableIconBase64(iconPath, ShortcutIconPixels);
        });
    }

    private static string? TryGetExecutableIconBase64(string path, int iconPixels = ShortcutIconPixels)
    {
        var shellIcon = TryGetShellIconBase64(path, false, iconPixels);
        if (!string.IsNullOrWhiteSpace(shellIcon))
        {
            return shellIcon;
        }

        try
        {
            using var extractedIcon = Icon.ExtractAssociatedIcon(path);
            if (extractedIcon is null)
            {
                return null;
            }

            using var sourceBitmap = extractedIcon.ToBitmap();
            using var resizedBitmap = ResizeBitmapIfNeeded(sourceBitmap, iconPixels, iconPixels);
            using var stream = new MemoryStream();
            resizedBitmap.Save(stream, ImageFormat.Png);
            return Convert.ToBase64String(stream.ToArray());
        }
        catch
        {
            return null;
        }
    }

    private static string? TryGetShellIconBase64(string path, bool isDirectory, int iconPixels = ShortcutIconPixels)
    {
        try
        {
            var normalizedPath = isDirectory ? NormalizeFolderTarget(path) : path.Trim();
            var attributes = isDirectory ? NativeMethods.FILE_ATTRIBUTE_DIRECTORY : NativeMethods.FILE_ATTRIBUTE_NORMAL;
            var flags = NativeMethods.SHGFI_ICON |
                        NativeMethods.SHGFI_LARGEICON |
                        NativeMethods.SHGFI_USEFILEATTRIBUTES;

            if ((isDirectory && Directory.Exists(normalizedPath)) || (!isDirectory && File.Exists(normalizedPath)))
            {
                flags = NativeMethods.SHGFI_ICON | NativeMethods.SHGFI_LARGEICON;
                attributes = 0;
            }

            var shinfo = new NativeMethods.SHFILEINFO();
            var result = NativeMethods.SHGetFileInfo(
                normalizedPath,
                attributes,
                ref shinfo,
                (uint)Marshal.SizeOf<NativeMethods.SHFILEINFO>(),
                flags);

            if (result == nint.Zero || shinfo.hIcon == nint.Zero)
            {
                return null;
            }

            try
            {
                using var icon = Icon.FromHandle(shinfo.hIcon);
                using var bitmap = icon.ToBitmap();
                using var resizedBitmap = ResizeBitmapIfNeeded(bitmap, iconPixels, iconPixels);
                using var stream = new MemoryStream();
                resizedBitmap.Save(stream, ImageFormat.Png);
                return Convert.ToBase64String(stream.ToArray());
            }
            finally
            {
                NativeMethods.DestroyIcon(shinfo.hIcon);
            }
        }
        catch
        {
            return null;
        }
    }

    private static string? ResolveShortcutIconPath(string target)
    {
        var trimmed = target.Trim();
        if (File.Exists(trimmed))
        {
            return trimmed;
        }

        var alias = Path.GetFileNameWithoutExtension(trimmed).ToLowerInvariant();
        return alias switch
        {
            "chrome" or "google-chrome" => ResolveExistingExecutablePath(ResolveChrome(null).FileName),
            "opera" => ResolveExistingExecutablePath(ResolveOpera(null).FileName),
            "spotify" => ResolveExistingExecutablePath(ResolveSpotify(null).FileName),
            "discord" => ResolveExistingExecutablePath(ResolveDiscordExecutablePath() ?? ResolveDiscord(null).FileName),
            _ => ResolveExistingExecutablePath(trimmed),
        };
    }

    private static string? ResolveExistingExecutablePath(string? candidate)
    {
        if (string.IsNullOrWhiteSpace(candidate))
        {
            return null;
        }

        return Path.IsPathRooted(candidate) && File.Exists(candidate)
            ? candidate
            : null;
    }

    private static string ResolveShortcutIconKind(string shortcutType, string target, string? iconBase64)
    {
        if (!string.IsNullOrWhiteSpace(iconBase64))
        {
            return "custom";
        }

        return shortcutType switch
        {
            "application" => "app",
            "store-app" => "app",
            "folder" => IsDriveRootPath(target) ? "drive" : "folder",
            "url" => "link",
            "cmd" or "powershell" => "terminal",
            "run" => "run",
            "hotkey" => "hotkey",
            _ => "app",
        };
    }

    private static string ResolveFileEntryIconKind(string path, bool isDirectory)
    {
        if (isDirectory)
        {
            return IsDriveRootPath(path) ? "drive" : "folder";
        }

        return "app";
    }

    private static string? ResolveFileEntryIconBase64(string path, bool isDirectory)
    {
        if (isDirectory)
        {
            return null;
        }

        var cacheKey = File.Exists(path)
            ? path
            : Path.GetExtension(path).ToLowerInvariant();
        if (string.IsNullOrWhiteSpace(cacheKey))
        {
            return null;
        }

        return FileIconCache.GetOrAdd(cacheKey, _ => TryGetShellIconBase64(path, isDirectory: false));
    }

    private static IReadOnlyList<string> NormalizeHotkeyKeys(IEnumerable<string> rawKeys)
    {
        var knownKeys = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        var normalized = new List<string>();
        foreach (var modifierId in HotkeyModifierOrder)
        {
            if (rawKeys.Any(key => string.Equals(key?.Trim(), modifierId, StringComparison.OrdinalIgnoreCase)))
            {
                normalized.Add(modifierId);
                knownKeys.Add(modifierId);
            }
        }

        foreach (var key in rawKeys)
        {
            var normalizedKey = key?.Trim().ToUpperInvariant();
            if (string.IsNullOrWhiteSpace(normalizedKey) || knownKeys.Contains(normalizedKey))
            {
                continue;
            }

            if (HotkeyKeyMap.ContainsKey(normalizedKey))
            {
                normalized.Add(normalizedKey);
                knownKeys.Add(normalizedKey);
            }
        }

        return normalized;
    }

    private static void ValidateHotkeyKeys(IReadOnlyList<string> hotkeyKeys)
    {
        if (hotkeyKeys.Count == 0)
        {
            throw new InvalidOperationException("Hotkey icin en az bir tus secilmeli.");
        }

        var hasPrimaryKey = false;
        foreach (var hotkeyKey in hotkeyKeys)
        {
            if (!HotkeyKeyMap.TryGetValue(hotkeyKey, out var spec))
            {
                throw new InvalidOperationException($"Desteklenmeyen hotkey tusu: {hotkeyKey}");
            }

            if (!spec.IsModifier)
            {
                hasPrimaryKey = true;
            }
        }

        if (!hasPrimaryKey)
        {
            throw new InvalidOperationException("Hotkey icin bir ana tus secilmeli.");
        }

        var hasCtrl = hotkeyKeys.Contains("LCTRL", StringComparer.OrdinalIgnoreCase) || hotkeyKeys.Contains("RCTRL", StringComparer.OrdinalIgnoreCase);
        var hasAlt = hotkeyKeys.Contains("LALT", StringComparer.OrdinalIgnoreCase) || hotkeyKeys.Contains("RALT", StringComparer.OrdinalIgnoreCase);
        var hasDelete = hotkeyKeys.Contains("DELETE", StringComparer.OrdinalIgnoreCase);
        if (hasCtrl && hasAlt && hasDelete)
        {
            throw new InvalidOperationException("Ctrl + Alt + Delete guvenli dikkat kombinasyonu desteklenmiyor.");
        }
    }

    private static string BuildHotkeyDisplayName(IReadOnlyList<string> hotkeyKeys)
    {
        return NormalizeHotkeyKeys(hotkeyKeys)
            .Select(key => HotkeyKeyMap.TryGetValue(key, out var spec) ? spec.Label : key)
            .DefaultIfEmpty("Tus kombinasyonu")
            .Aggregate((left, right) => $"{left} + {right}");
    }

    private static void SendHotkeyCombination(IReadOnlyList<string> hotkeyKeys)
    {
        var normalized = NormalizeHotkeyKeys(hotkeyKeys);
        ValidateHotkeyKeys(normalized);

        if (TryExecuteWellKnownHotkey(normalized))
        {
            return;
        }

        var keySpecs = normalized.Select(key => HotkeyKeyMap[key]).ToList();
        var modifierSpecs = keySpecs.Where(spec => spec.IsModifier).ToList();
        var primarySpecs = keySpecs.Where(spec => !spec.IsModifier).ToList();

        try
        {
            foreach (var modifier in modifierSpecs)
            {
                SendVirtualKey(modifier);
            }

            if (modifierSpecs.Count > 0)
            {
                Thread.Sleep(12);
            }

            foreach (var primarySpec in primarySpecs)
            {
                SendVirtualKey(primarySpec);
                SendVirtualKey(primarySpec, keyUp: true);
                Thread.Sleep(12);
            }
        }
        finally
        {
            for (var index = modifierSpecs.Count - 1; index >= 0; index--)
            {
                SendVirtualKey(modifierSpecs[index], keyUp: true);
            }
        }
    }

    private static bool TryExecuteWellKnownHotkey(IReadOnlyList<string> hotkeyKeys)
    {
        var modifierIds = hotkeyKeys.Where(key => HotkeyKeyMap[key].IsModifier).ToArray();
        var primaryKeys = hotkeyKeys.Select(key => HotkeyKeyMap[key]).Where(spec => !spec.IsModifier).ToArray();
        if (primaryKeys.Length != 1)
        {
            return false;
        }

        var primaryKey = primaryKeys[0];

        var hasWindowsModifier = modifierIds.Any(key =>
            string.Equals(key, "LWIN", StringComparison.OrdinalIgnoreCase) ||
            string.Equals(key, "RWIN", StringComparison.OrdinalIgnoreCase));

        if (hasWindowsModifier
            && modifierIds.Length == 1
            && string.Equals(primaryKey.Id, "D", StringComparison.OrdinalIgnoreCase))
        {
            return TryToggleDesktop();
        }

        return false;
    }

    private static bool TryToggleDesktop()
    {
        object? shell = null;
        try
        {
            var shellType = Type.GetTypeFromProgID("Shell.Application");
            if (shellType is null)
            {
                return false;
            }

            shell = Activator.CreateInstance(shellType);
            if (shell is null)
            {
                return false;
            }

            shellType.InvokeMember("ToggleDesktop", System.Reflection.BindingFlags.InvokeMethod, null, shell, null);
            return true;
        }
        catch
        {
            return false;
        }
        finally
        {
            if (shell is not null && Marshal.IsComObject(shell))
            {
                Marshal.FinalReleaseComObject(shell);
            }
        }
    }

    private static void SendVirtualKey(HotkeyKeySpec keySpec, bool keyUp = false)
    {
        var mappedScanCode = NativeMethods.MapVirtualKey((uint)keySpec.Key, NativeMethods.MAPVK_VK_TO_VSC_EX);
        var scanCode = (ushort)(mappedScanCode & 0xFF);
        var flags = keyUp ? NativeMethods.KEYEVENTF_KEYUP : 0u;
        if (scanCode != 0)
        {
            flags |= NativeMethods.KEYEVENTF_SCANCODE;
        }

        if (keySpec.IsExtended || (mappedScanCode & 0xFF00) != 0)
        {
            flags |= NativeMethods.KEYEVENTF_EXTENDEDKEY;
        }

        var input = new NativeMethods.INPUT
        {
            type = NativeMethods.INPUT_KEYBOARD,
            U = new NativeMethods.InputUnion
            {
                ki = new NativeMethods.KEYBDINPUT
                {
                    wVk = scanCode == 0 ? (ushort)keySpec.Key : (ushort)0,
                    wScan = scanCode,
                    dwFlags = flags,
                    time = 0,
                    dwExtraInfo = 0,
                },
            },
        };

        var sent = NativeMethods.SendInput(1, [input], Marshal.SizeOf<NativeMethods.INPUT>());
        if (sent != 0)
        {
            return;
        }

        var legacyScanCode = scanCode == 0
            ? (byte)NativeMethods.MapVirtualKey((uint)keySpec.Key, NativeMethods.MAPVK_VK_TO_VSC)
            : (byte)scanCode;
        var legacyFlags = keyUp ? NativeMethods.KEYEVENTF_KEYUP : 0u;
        if (keySpec.IsExtended || (mappedScanCode & 0xFF00) != 0)
        {
            legacyFlags |= NativeMethods.KEYEVENTF_EXTENDEDKEY;
        }

        NativeMethods.keybd_event((byte)keySpec.Key, legacyScanCode, legacyFlags, nint.Zero);
    }
    private static Dictionary<string, HotkeyKeySpec> BuildHotkeyKeyMap()
    {
        var keys = new Dictionary<string, HotkeyKeySpec>(StringComparer.OrdinalIgnoreCase)
        {
            ["LCTRL"] = new("LCTRL", "Left Ctrl", Keys.LControlKey, IsModifier: true),
            ["RCTRL"] = new("RCTRL", "Right Ctrl", Keys.RControlKey, IsModifier: true, IsExtended: true),
            ["LSHIFT"] = new("LSHIFT", "Left Shift", Keys.LShiftKey, IsModifier: true),
            ["RSHIFT"] = new("RSHIFT", "Right Shift", Keys.RShiftKey, IsModifier: true),
            ["LALT"] = new("LALT", "Left Alt", Keys.LMenu, IsModifier: true),
            ["RALT"] = new("RALT", "Right Alt", Keys.RMenu, IsModifier: true, IsExtended: true),
            ["LWIN"] = new("LWIN", "Left Win", Keys.LWin, IsModifier: true, IsExtended: true),
            ["RWIN"] = new("RWIN", "Right Win", Keys.RWin, IsModifier: true, IsExtended: true),
        };

        foreach (var character in Enumerable.Range('A', 26).Select(value => (char)value))
        {
            keys[character.ToString()] = new HotkeyKeySpec(character.ToString(), character.ToString(), (Keys)character);
        }

        foreach (var digit in Enumerable.Range(0, 10))
        {
            var id = $"DIGIT_{digit}";
            keys[id] = new HotkeyKeySpec(id, digit.ToString(), (Keys)((int)Keys.D0 + digit));
        }

        foreach (var functionKey in Enumerable.Range(1, 24))
        {
            var id = $"F{functionKey}";
            keys[id] = new HotkeyKeySpec(id, id, (Keys)((int)Keys.F1 + (functionKey - 1)));
        }

        HotkeyKeySpec[] additionalKeys =
        [
            new("SPACE", "Space", Keys.Space),
            new("TAB", "Tab", Keys.Tab),
            new("ENTER", "Enter", Keys.Enter),
            new("ESC", "Esc", Keys.Escape),
            new("BACKSPACE", "Backspace", Keys.Back),
            new("DELETE", "Delete", Keys.Delete, IsExtended: true),
            new("INSERT", "Insert", Keys.Insert, IsExtended: true),
            new("HOME", "Home", Keys.Home, IsExtended: true),
            new("END", "End", Keys.End, IsExtended: true),
            new("PAGE_UP", "Page Up", Keys.PageUp, IsExtended: true),
            new("PAGE_DOWN", "Page Down", Keys.PageDown, IsExtended: true),
            new("ARROW_UP", "Arrow Up", Keys.Up, IsExtended: true),
            new("ARROW_DOWN", "Arrow Down", Keys.Down, IsExtended: true),
            new("ARROW_LEFT", "Arrow Left", Keys.Left, IsExtended: true),
            new("ARROW_RIGHT", "Arrow Right", Keys.Right, IsExtended: true),
            new("PRINT_SCREEN", "Print Screen", Keys.PrintScreen, IsExtended: true),
            new("PAUSE", "Pause", Keys.Pause),
            new("CAPS_LOCK", "Caps Lock", Keys.CapsLock),
            new("NUM_LOCK", "Num Lock", Keys.NumLock, IsExtended: true),
            new("SCROLL_LOCK", "Scroll Lock", Keys.Scroll),
            new("APPS", "Apps / Menu", Keys.Apps, IsExtended: true),
            new("MINUS", "-", Keys.OemMinus),
            new("EQUALS", "=", Keys.Oemplus),
            new("LBRACKET", "[", Keys.OemOpenBrackets),
            new("RBRACKET", "]", Keys.Oem6),
            new("BACKSLASH", "\\", Keys.Oem5),
            new("SEMICOLON", ";", Keys.Oem1),
            new("QUOTE", "'", Keys.Oem7),
            new("BACKQUOTE", "`", Keys.Oemtilde),
            new("COMMA", ",", Keys.Oemcomma),
            new("PERIOD", ".", Keys.OemPeriod),
            new("SLASH", "/", Keys.OemQuestion),
            new("NUMPAD_0", "Numpad 0", Keys.NumPad0),
            new("NUMPAD_1", "Numpad 1", Keys.NumPad1),
            new("NUMPAD_2", "Numpad 2", Keys.NumPad2),
            new("NUMPAD_3", "Numpad 3", Keys.NumPad3),
            new("NUMPAD_4", "Numpad 4", Keys.NumPad4),
            new("NUMPAD_5", "Numpad 5", Keys.NumPad5),
            new("NUMPAD_6", "Numpad 6", Keys.NumPad6),
            new("NUMPAD_7", "Numpad 7", Keys.NumPad7),
            new("NUMPAD_8", "Numpad 8", Keys.NumPad8),
            new("NUMPAD_9", "Numpad 9", Keys.NumPad9),
            new("NUMPAD_ADD", "Numpad +", Keys.Add),
            new("NUMPAD_SUBTRACT", "Numpad -", Keys.Subtract),
            new("NUMPAD_MULTIPLY", "Numpad *", Keys.Multiply),
            new("NUMPAD_DIVIDE", "Numpad /", Keys.Divide, IsExtended: true),
            new("NUMPAD_DECIMAL", "Numpad .", Keys.Decimal),
            new("NUMPAD_ENTER", "Numpad Enter", Keys.Enter, IsExtended: true),
        ];

        foreach (var additionalKey in additionalKeys)
        {
            keys[additionalKey.Id] = additionalKey;
        }

        return keys;
    }

    private static string? FindExecutableInAppDirectories(IEnumerable<string> roots, IEnumerable<string> appDirectoryPatterns, IEnumerable<string> fileNames)
    {
        var comparer = StringComparer.OrdinalIgnoreCase;

        foreach (var root in roots.Where(Directory.Exists))
        {
            foreach (var pattern in appDirectoryPatterns)
            {
                IEnumerable<string> appDirectories;
                try
                {
                    appDirectories = Directory.EnumerateDirectories(root, pattern, SearchOption.TopDirectoryOnly);
                }
                catch
                {
                    continue;
                }

                foreach (var appDirectory in appDirectories)
                {
                    foreach (var fileName in fileNames)
                    {
                        var directPath = Path.Combine(appDirectory, fileName);
                        if (File.Exists(directPath))
                        {
                            return directPath;
                        }
                    }

                    try
                    {
                        var nestedPath = Directory
                            .EnumerateFiles(appDirectory, "*.exe", SearchOption.AllDirectories)
                            .Where(path => fileNames.Any(fileName => comparer.Equals(Path.GetFileName(path), fileName)))
                            .OrderBy(path => comparer.Equals(Path.GetFileName(path), "launcher.exe") ? 0 : 1)
                            .FirstOrDefault();

                        if (!string.IsNullOrWhiteSpace(nestedPath))
                        {
                            return nestedPath;
                        }
                    }
                    catch
                    {
                        // Ignore folders we cannot enumerate.
                    }
                }
            }
        }

        return null;
    }

    private static ProcessStartInfo ResolveDiscord(string? arguments)
    {
        var updatePath = Path.Combine(LocalAppData, "Discord", "Update.exe");
        if (File.Exists(updatePath))
        {
            var mergedArguments = MergeArguments("--processStart Discord.exe", arguments);
            return CreateShellStartInfo(updatePath, mergedArguments);
        }

        var discordBasePath = Path.Combine(LocalAppData, "Discord");
        if (Directory.Exists(discordBasePath))
        {
            var discordExecutable = Directory
                .EnumerateDirectories(discordBasePath, "app-*")
                .OrderByDescending(path => path)
                .Select(path => Path.Combine(path, "Discord.exe"))
                .FirstOrDefault(File.Exists);

            if (!string.IsNullOrWhiteSpace(discordExecutable))
            {
                return CreateShellStartInfo(discordExecutable, arguments);
            }
        }

        return CreateShellStartInfo("discord:", arguments);
    }

    private static string? ResolveDiscordExecutablePath()
    {
        var discordBasePath = Path.Combine(LocalAppData, "Discord");
        if (!Directory.Exists(discordBasePath))
        {
            return null;
        }

        return Directory
            .EnumerateDirectories(discordBasePath, "app-*")
            .OrderByDescending(path => path)
            .Select(path => Path.Combine(path, "Discord.exe"))
            .FirstOrDefault(File.Exists);
    }

    private static ProcessStartInfo CreateShellStartInfo(string fileName, string? arguments) => new()
    {
        FileName = fileName,
        Arguments = arguments ?? string.Empty,
        UseShellExecute = true,
        WorkingDirectory = ResolveWorkingDirectory(fileName),
    };

    private static ProcessStartInfo CreateConsoleStartInfo(string fileName, string arguments) => new()
    {
        FileName = fileName,
        Arguments = arguments,
        UseShellExecute = true,
        WorkingDirectory = Environment.GetFolderPath(Environment.SpecialFolder.UserProfile),
    };

    private static string ResolveWorkingDirectory(string fileName)
    {
        if (string.IsNullOrWhiteSpace(fileName) || !Path.IsPathRooted(fileName) || !File.Exists(fileName))
        {
            return string.Empty;
        }

        return Path.GetDirectoryName(fileName) ?? string.Empty;
    }

    private static string MergeArguments(string baseArguments, string? extraArguments)
    {
        if (string.IsNullOrWhiteSpace(extraArguments))
        {
            return baseArguments;
        }

        return $"{baseArguments} {extraArguments}".Trim();
    }

    private static string EncodePowerShellCommand(string command)
    {
        var bytes = Encoding.Unicode.GetBytes(command);
        return Convert.ToBase64String(bytes);
    }

    private static HttpClient CreateSystemInfoHttpClient()
    {
        var client = new HttpClient
        {
            Timeout = TimeSpan.FromSeconds(4),
        };
        client.DefaultRequestHeaders.UserAgent.ParseAdd("PcRemoteAgent/1.0");
        client.DefaultRequestHeaders.Accept.ParseAdd("text/plain,application/json,*/*;q=0.5");
        return client;
    }

    private static HttpClient CreateMetadataHttpClient()
    {
        var client = new HttpClient
        {
            Timeout = TimeSpan.FromSeconds(8),
        };
        client.DefaultRequestHeaders.UserAgent.ParseAdd("PcRemoteAgent/1.0");
        client.DefaultRequestHeaders.Accept.ParseAdd("text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,image/png,image/*;q=0.8,*/*;q=0.5");
        return client;
    }

    private static string NormalizeFolderTarget(string target)
    {
        var trimmed = target.Trim().Trim('"');
        if (trimmed.Length == 2 && trimmed[1] == ':')
        {
            return $"{trimmed}{Path.DirectorySeparatorChar}";
        }

        return trimmed;
    }

    private static string NormalizeAppsFolderTarget(string target)
    {
        var trimmed = target.Trim().Trim('"');
        if (trimmed.Equals("shell:AppsFolder", StringComparison.OrdinalIgnoreCase))
        {
            return trimmed;
        }

        if (trimmed.StartsWith("shell:AppsFolder\\", StringComparison.OrdinalIgnoreCase))
        {
            return trimmed;
        }

        if (trimmed.StartsWith("shell:AppsFolder/", StringComparison.OrdinalIgnoreCase))
        {
            return "shell:AppsFolder\\" + trimmed["shell:AppsFolder/".Length..];
        }

        return BuildAppsFolderTarget(trimmed);
    }

    private static string BuildAppsFolderTarget(string appId)
    {
        var trimmed = appId.Trim().Trim('"');
        return trimmed.StartsWith("shell:AppsFolder", StringComparison.OrdinalIgnoreCase)
            ? NormalizeAppsFolderTarget(trimmed)
            : $"shell:AppsFolder\\{trimmed}";
    }

    private static bool IsDriveRootPath(string target)
    {
        var normalized = NormalizeFolderTarget(target);
        var root = Path.GetPathRoot(normalized);
        return !string.IsNullOrWhiteSpace(root) &&
               string.Equals(
                   Path.TrimEndingDirectorySeparator(root),
                   Path.TrimEndingDirectorySeparator(normalized),
                   StringComparison.OrdinalIgnoreCase);
    }

    private static string QuoteArgument(string value)
    {
        return value.Contains(' ') ? $"\"{value}\"" : value;
    }

    private static string ResolveContentType(string path)
    {
        return Path.GetExtension(path).ToLowerInvariant() switch
        {
            ".txt" => "text/plain",
            ".json" => "application/json",
            ".jpg" or ".jpeg" => "image/jpeg",
            ".png" => "image/png",
            ".gif" => "image/gif",
            ".webp" => "image/webp",
            ".pdf" => "application/pdf",
            ".zip" => "application/zip",
            ".mp3" => "audio/mpeg",
            ".mp4" => "video/mp4",
            _ => "application/octet-stream",
        };
    }

    private static Bitmap ResizeBitmapIfNeeded(Bitmap source, int maxWidth, int maxHeight)
    {
        if ((maxWidth <= 0 && maxHeight <= 0) || (source.Width <= maxWidth && source.Height <= maxHeight && maxWidth > 0 && maxHeight > 0))
        {
            return new Bitmap(source);
        }

        var widthScale = maxWidth > 0 ? maxWidth / (double)source.Width : double.PositiveInfinity;
        var heightScale = maxHeight > 0 ? maxHeight / (double)source.Height : double.PositiveInfinity;
        var scale = Math.Min(widthScale, heightScale);
        if (double.IsInfinity(scale) || scale >= 1)
        {
            return new Bitmap(source);
        }

        var targetWidth = Math.Max(1, (int)Math.Round(source.Width * scale));
        var targetHeight = Math.Max(1, (int)Math.Round(source.Height * scale));
        var resized = new Bitmap(targetWidth, targetHeight);
        using var graphics = Graphics.FromImage(resized);
        graphics.InterpolationMode = InterpolationMode.HighQualityBicubic;
        graphics.SmoothingMode = SmoothingMode.HighQuality;
        graphics.PixelOffsetMode = PixelOffsetMode.HighQuality;
        graphics.DrawImage(source, 0, 0, targetWidth, targetHeight);
        return resized;
    }

    private static long ToUnixTimeMilliseconds(DateTime value)
    {
        if (value == DateTime.MinValue)
        {
            return 0;
        }

        return new DateTimeOffset(DateTime.SpecifyKind(value, DateTimeKind.Utc)).ToUnixTimeMilliseconds();
    }

    private static IReadOnlyList<RemoteProcessEntry> GetVisibleProcesses(bool includeIcons)
    {
        var foregroundHandle = NativeMethods.GetForegroundWindow();
        var processes = new Dictionary<int, RemoteProcessEntry>();

        NativeMethods.EnumWindows((windowHandle, _) =>
        {
            if (!NativeMethods.IsWindowVisible(windowHandle))
            {
                return true;
            }

            var titleLength = NativeMethods.GetWindowTextLength(windowHandle);
            if (titleLength <= 0)
            {
                return true;
            }

            var titleBuilder = new StringBuilder(titleLength + 1);
            NativeMethods.GetWindowText(windowHandle, titleBuilder, titleBuilder.Capacity);
            var windowTitle = titleBuilder.ToString().Trim();
            if (string.IsNullOrWhiteSpace(windowTitle))
            {
                return true;
            }

            NativeMethods.GetWindowThreadProcessId(windowHandle, out var processIdValue);
            if (processIdValue == 0)
            {
                return true;
            }

            var processId = unchecked((int)processIdValue);
            try
            {
                using var process = Process.GetProcessById(processId);
                var displayName = string.IsNullOrWhiteSpace(process.MainWindowTitle) ? windowTitle : process.MainWindowTitle;
                processes[processId] = new RemoteProcessEntry(
                    ProcessId: processId,
                    ProcessName: process.ProcessName,
                    DisplayName: displayName,
                    WindowTitle: windowTitle,
                    IsForeground: windowHandle == foregroundHandle,
                    MemoryMb: Math.Round(process.WorkingSet64 / (1024d * 1024d), 1),
                    Publisher: TryGetProcessPublisher(process),
                    IconBase64: includeIcons ? TryGetProcessIconBase64(process) : null);
            }
            catch
            {
                // Ignore processes that exit during enumeration.
            }

            return true;
        }, nint.Zero);

        return processes.Values
            .OrderByDescending(process => process.IsForeground)
            .ThenBy(process => process.DisplayName, StringComparer.OrdinalIgnoreCase)
            .ToArray();
    }

    private static nint FindMainWindowForProcess(int processId)
    {
        nint bestHandle = nint.Zero;
        NativeMethods.EnumWindows((windowHandle, _) =>
        {
            if (!NativeMethods.IsWindowVisible(windowHandle))
            {
                return true;
            }

            var titleLength = NativeMethods.GetWindowTextLength(windowHandle);
            if (titleLength <= 0)
            {
                return true;
            }

            NativeMethods.GetWindowThreadProcessId(windowHandle, out var windowProcessId);
            if (unchecked((int)windowProcessId) == processId)
            {
                bestHandle = windowHandle;
                return false;
            }

            return true;
        }, nint.Zero);

        return bestHandle;
    }

    private static IReadOnlyList<nint> FindWindowCandidatesForProcess(Process process)
    {
        var handles = new List<nint>();
        var seen = new HashSet<nint>();

        void AddHandle(nint handle)
        {
            if (handle == nint.Zero || !seen.Add(handle))
            {
                return;
            }

            handles.Add(handle);
        }

        AddHandle(process.MainWindowHandle);
        NativeMethods.EnumWindows((windowHandle, _) =>
        {
            NativeMethods.GetWindowThreadProcessId(windowHandle, out var windowProcessId);
            if (unchecked((int)windowProcessId) == process.Id && IsFocusableWindowCandidate(windowHandle))
            {
                AddHandle(windowHandle);
                var rootOwner = NativeMethods.GetAncestor(windowHandle, NativeMethods.GA_ROOTOWNER);
                if (rootOwner != nint.Zero)
                {
                    NativeMethods.GetWindowThreadProcessId(rootOwner, out var rootProcessId);
                    if (unchecked((int)rootProcessId) == process.Id)
                    {
                        AddHandle(rootOwner);
                    }
                }
            }

            return true;
        }, nint.Zero);

        try
        {
            foreach (ProcessThread thread in process.Threads)
            {
                try
                {
                    NativeMethods.EnumThreadWindows((uint)thread.Id, (windowHandle, _) =>
                    {
                        if (IsFocusableWindowCandidate(windowHandle))
                        {
                            AddHandle(windowHandle);
                        }
                        return true;
                    }, nint.Zero);
                }
                finally
                {
                    thread.Dispose();
                }
            }
        }
        catch
        {
            // Some protected processes do not allow full thread enumeration.
        }

        return handles
            .Where(handle => handle != nint.Zero)
            .Distinct()
            .OrderByDescending(handle => GetWindowTitle(handle).Length > 0)
            .ThenByDescending(handle => NativeMethods.IsIconic(handle))
            .ToArray();
    }

    private static bool IsFocusableWindowCandidate(nint windowHandle)
    {
        return windowHandle != nint.Zero
            && (NativeMethods.IsWindowVisible(windowHandle) || NativeMethods.IsIconic(windowHandle));
    }

    private static bool TryFocusWindow(nint windowHandle, out string detail)
    {
        var currentThreadId = NativeMethods.GetCurrentThreadId();
        var targetThreadId = NativeMethods.GetWindowThreadProcessId(windowHandle, out _);
        var foregroundWindow = NativeMethods.GetForegroundWindow();
        var foregroundThreadId = foregroundWindow == nint.Zero
            ? 0
            : NativeMethods.GetWindowThreadProcessId(foregroundWindow, out _);

        var attachedCurrent = false;
        var attachedForeground = false;
        try
        {
            NativeMethods.ShowWindow(windowHandle, NativeMethods.SW_RESTORE);
            NativeMethods.ShowWindow(windowHandle, NativeMethods.SW_SHOW);
            NativeMethods.BringWindowToTop(windowHandle);

            if (targetThreadId != 0 && currentThreadId != 0 && targetThreadId != currentThreadId)
            {
                attachedCurrent = NativeMethods.AttachThreadInput(currentThreadId, targetThreadId, true);
            }
            if (targetThreadId != 0 && foregroundThreadId != 0 && targetThreadId != foregroundThreadId)
            {
                attachedForeground = NativeMethods.AttachThreadInput(foregroundThreadId, targetThreadId, true);
            }

            NativeMethods.SetActiveWindow(windowHandle);
            NativeMethods.BringWindowToTop(windowHandle);
            var foregroundSet = NativeMethods.SetForegroundWindow(windowHandle);
            var focusedWindow = NativeMethods.GetForegroundWindow();
            var focused = focusedWindow == windowHandle
                || NativeMethods.GetAncestor(focusedWindow, NativeMethods.GA_ROOTOWNER) == windowHandle
                || NativeMethods.GetAncestor(windowHandle, NativeMethods.GA_ROOTOWNER) == focusedWindow;

            detail = focused
                ? $"foregroundSet={foregroundSet}, attachCurrent={attachedCurrent}, attachForeground={attachedForeground}"
                : $"foregroundSet={foregroundSet}, foreground=0x{focusedWindow.ToInt64():X}, win32={Marshal.GetLastWin32Error()}";
            return focused;
        }
        finally
        {
            if (attachedForeground)
            {
                NativeMethods.AttachThreadInput(foregroundThreadId, targetThreadId, false);
            }
            if (attachedCurrent)
            {
                NativeMethods.AttachThreadInput(currentThreadId, targetThreadId, false);
            }
        }
    }

    private static string GetWindowTitle(nint windowHandle)
    {
        var length = Math.Max(0, NativeMethods.GetWindowTextLength(windowHandle));
        if (length == 0)
        {
            return string.Empty;
        }

        var builder = new StringBuilder(length + 1);
        NativeMethods.GetWindowText(windowHandle, builder, builder.Capacity);
        return builder.ToString();
    }

    private static IReadOnlyList<RemoteProcessEntry> GetAllProcesses(bool includeIcons)
    {
        return Process.GetProcesses()
            .Select(process =>
            {
                try
                {
                    return new RemoteProcessEntry(
                        ProcessId: process.Id,
                        ProcessName: process.ProcessName,
                        DisplayName: string.IsNullOrWhiteSpace(process.MainWindowTitle) ? process.ProcessName : process.MainWindowTitle,
                        WindowTitle: process.MainWindowTitle,
                        IsForeground: false,
                        MemoryMb: Math.Round(process.WorkingSet64 / (1024d * 1024d), 1),
                        Publisher: TryGetProcessPublisher(process),
                        IconBase64: includeIcons ? TryGetProcessIconBase64(process) : null);
                }
                catch
                {
                    return null;
                }
                finally
                {
                    process.Dispose();
                }
            })
            .Where(process => process is not null)
            .Cast<RemoteProcessEntry>()
            .OrderBy(process => process.ProcessName, StringComparer.OrdinalIgnoreCase)
            .ToArray();
    }

    private static string? TryGetProcessPublisher(Process process)
    {
        try
        {
            var executablePath = TryGetProcessExecutablePath(process);
            if (string.IsNullOrWhiteSpace(executablePath) || !File.Exists(executablePath))
            {
                return null;
            }

            var companyName = FileVersionInfo.GetVersionInfo(executablePath).CompanyName;
            return string.IsNullOrWhiteSpace(companyName) ? null : companyName.Trim();
        }
        catch
        {
            return null;
        }
    }

    private static string? TryGetProcessIconBase64(Process process)
    {
        try
        {
            var executablePath = TryGetProcessExecutablePath(process);
            if (string.IsNullOrWhiteSpace(executablePath) || !File.Exists(executablePath))
            {
                return null;
            }

            var cacheKey = $"process|{executablePath}";
            if (ProcessIconCache.TryGetValue(cacheKey, out var cachedIcon) && !string.IsNullOrWhiteSpace(cachedIcon))
            {
                return cachedIcon;
            }

            var iconBase64 = TryGetExecutableIconBase64(executablePath, ProcessIconPixels);
            if (!string.IsNullOrWhiteSpace(iconBase64))
            {
                ProcessIconCache[cacheKey] = iconBase64;
            }

            return iconBase64;
        }
        catch
        {
            return null;
        }
    }

    private static string? TryGetProcessExecutablePath(Process process)
    {
        try
        {
            var executablePath = process.MainModule?.FileName;
            if (!string.IsNullOrWhiteSpace(executablePath))
            {
                return executablePath;
            }
        }
        catch
        {
            // Some protected/elevated processes deny MainModule; the Win32 query below is lighter.
        }

        return TryQueryFullProcessImageName(process.Id);
    }

    private static string? TryQueryFullProcessImageName(int processId)
    {
        var handle = NativeMethods.OpenProcess(NativeMethods.PROCESS_QUERY_LIMITED_INFORMATION, false, processId);
        if (handle == nint.Zero)
        {
            return null;
        }

        try
        {
            var buffer = new StringBuilder(32768);
            var size = buffer.Capacity;
            if (!NativeMethods.QueryFullProcessImageName(handle, 0, buffer, ref size) || size <= 0)
            {
                return null;
            }

            return buffer.ToString(0, size);
        }
        catch
        {
            return null;
        }
        finally
        {
            NativeMethods.CloseHandle(handle);
        }
    }

    private Task<T> InvokeOnUiThreadAsync<T>(Func<T> action)
    {
        if (!_dispatcher.InvokeRequired)
        {
            return Task.FromResult(action());
        }

        var completion = new TaskCompletionSource<T>(TaskCreationOptions.RunContinuationsAsynchronously);
        _dispatcher.BeginInvoke(new MethodInvoker(() =>
        {
            try
            {
                completion.SetResult(action());
            }
            catch (Exception exception)
            {
                completion.SetException(exception);
            }
        }));

        return completion.Task;
    }

    private async Task<CommandExecutionResult> InvokeOnUiThreadAsync(Func<CommandExecutionResult> action)
    {
        return await InvokeOnUiThreadAsync<CommandExecutionResult>(action).ConfigureAwait(false);
    }

    private static void TapVirtualKey(byte key)
    {
        NativeMethods.keybd_event(key, 0, 0, nint.Zero);
        NativeMethods.keybd_event(key, 0, NativeMethods.KEYEVENTF_KEYUP, nint.Zero);
    }

    private static CameraCaptureRequest ReadCameraCaptureRequest(JsonElement payload)
    {
        var cameraId = ReadRequiredString(payload, "cameraId").Trim();
        var liveModeValue = ReadOptionalString(payload, "liveMode")?.Trim().ToLowerInvariant() ?? "session";
        var liveMode = liveModeValue == "reopen" ? CameraLiveMode.Reopen : CameraLiveMode.Session;
        var maxWidth = Math.Max(0, ReadOptionalInt(payload, "maxWidth", 1280));
        var maxHeight = Math.Max(0, ReadOptionalInt(payload, "maxHeight", 720));
        var quality = Math.Clamp(ReadOptionalInt(payload, "quality", 72), 35, 90);
        return new CameraCaptureRequest(cameraId, liveMode, maxWidth, maxHeight, quality);
    }

    private static string ReadRequiredString(JsonElement payload, string propertyName)
    {
        if (payload.ValueKind != JsonValueKind.Object)
        {
            throw new InvalidOperationException($"{propertyName} gerekli.");
        }

        if (!payload.TryGetProperty(propertyName, out var property) || property.ValueKind != JsonValueKind.String)
        {
            throw new InvalidOperationException($"{propertyName} gerekli.");
        }

        return property.GetString() ?? throw new InvalidOperationException($"{propertyName} gerekli.");
    }

    private static string? ReadOptionalString(JsonElement payload, string propertyName)
    {
        if (payload.ValueKind != JsonValueKind.Object)
        {
            return null;
        }

        if (!payload.TryGetProperty(propertyName, out var property) || property.ValueKind == JsonValueKind.Null)
        {
            return null;
        }

        return property.ValueKind == JsonValueKind.String ? property.GetString() : property.ToString();
    }

    private static IReadOnlyList<string> ReadRequiredStringArray(JsonElement payload, string propertyName)
    {
        if (payload.ValueKind != JsonValueKind.Object ||
            !payload.TryGetProperty(propertyName, out var property) ||
            property.ValueKind != JsonValueKind.Array)
        {
            throw new InvalidOperationException($"{propertyName} gerekli.");
        }

        return property.EnumerateArray()
            .Where(item => item.ValueKind == JsonValueKind.String)
            .Select(item => item.GetString() ?? string.Empty)
            .Where(item => !string.IsNullOrWhiteSpace(item))
            .ToArray();
    }

    private static IReadOnlyList<int> ReadOptionalIntArray(JsonElement payload, string propertyName)
    {
        if (payload.ValueKind != JsonValueKind.Object ||
            !payload.TryGetProperty(propertyName, out var property) ||
            property.ValueKind != JsonValueKind.Array)
        {
            return Array.Empty<int>();
        }

        return property.EnumerateArray()
            .Select(item => item.TryGetInt32(out var value) ? value : 0)
            .Where(value => value != 0)
            .ToArray();
    }

    private static int ReadRequiredInt(JsonElement payload, string propertyName)
    {
        if (payload.ValueKind != JsonValueKind.Object)
        {
            throw new InvalidOperationException($"{propertyName} gerekli.");
        }

        if (!payload.TryGetProperty(propertyName, out var property) || !property.TryGetInt32(out var value))
        {
            throw new InvalidOperationException($"{propertyName} gerekli.");
        }

        return value;
    }

    private static int ReadOptionalInt(JsonElement payload, string propertyName, int fallback)
    {
        if (payload.ValueKind != JsonValueKind.Object)
        {
            return fallback;
        }

        if (!payload.TryGetProperty(propertyName, out var property) || !property.TryGetInt32(out var value))
        {
            return fallback;
        }

        return value;
    }

    private static double ReadOptionalDouble(JsonElement payload, string propertyName, double fallback)
    {
        if (payload.ValueKind != JsonValueKind.Object)
        {
            return fallback;
        }

        if (!payload.TryGetProperty(propertyName, out var property) || !property.TryGetDouble(out var value))
        {
            return fallback;
        }

        return value;
    }

    private static bool ReadOptionalBool(JsonElement payload, string propertyName, bool fallback)
    {
        if (payload.ValueKind != JsonValueKind.Object)
        {
            return fallback;
        }

        if (!payload.TryGetProperty(propertyName, out var property))
        {
            return fallback;
        }

        return property.ValueKind == JsonValueKind.True
            ? true
            : property.ValueKind == JsonValueKind.False
                ? false
                : fallback;
    }
}





