using System.Diagnostics;
using System.Text;

namespace PcRemoteAgent.Services;

internal static class AutoStartTaskManager
{
    public const string TaskName = "UzaktanBildirimAgent";

    public static bool IsEnabled(string? executablePath = null)
    {
        if (string.IsNullOrWhiteSpace(executablePath))
        {
            var result = RunPowerShell(
                "$task = Get-ScheduledTask -TaskName 'UzaktanBildirimAgent' -ErrorAction SilentlyContinue; if ($null -ne $task) { exit 0 } exit 1",
                throwOnFailure: false);

            return result.ExitCode == 0;
        }

        var normalizedExecutablePath = NormalizePath(executablePath);
        var script = $$"""
            $task = Get-ScheduledTask -TaskName '{{EscapePowerShellLiteral(TaskName)}}' -ErrorAction SilentlyContinue
            if ($null -eq $task) {
                exit 1
            }

            $currentPath = '{{EscapePowerShellLiteral(normalizedExecutablePath)}}'
            $taskPath = $task.Actions | Select-Object -First 1 -ExpandProperty Execute
            if ([string]::IsNullOrWhiteSpace($taskPath)) {
                exit 1
            }

            try {
                $taskPath = [System.IO.Path]::GetFullPath($taskPath)
            } catch {
            }

            if ($taskPath.Trim().ToLowerInvariant() -eq $currentPath.Trim().ToLowerInvariant()) {
                exit 0
            }

            exit 1
            """;

        var pathCheckResult = RunPowerShell(
            script,
            throwOnFailure: false);

        return pathCheckResult.ExitCode == 0;
    }

    public static void SetEnabled(string executablePath, bool enabled)
    {
        if (enabled)
        {
            Register(executablePath);
            return;
        }

        Unregister();
    }

    private static void Register(string executablePath)
    {
        if (string.IsNullOrWhiteSpace(executablePath) || !File.Exists(executablePath))
        {
            throw new FileNotFoundException("Otomatik baslatma icin exe dosyasi bulunamadi.", executablePath);
        }

        var workingDirectory = Path.GetDirectoryName(executablePath);
        if (string.IsNullOrWhiteSpace(workingDirectory))
        {
            throw new InvalidOperationException("Exe klasoru belirlenemedi.");
        }

        var description = "Uzaktan Bildirim Ajan uygulamasini kullanici oturum actiginda yonetici olarak baslatir.";
        var script = $$"""
            $ErrorActionPreference = 'Stop'
            $userId = [System.Security.Principal.WindowsIdentity]::GetCurrent().Name
            $action = New-ScheduledTaskAction -Execute '{{EscapePowerShellLiteral(executablePath)}}' -WorkingDirectory '{{EscapePowerShellLiteral(workingDirectory)}}'
            $trigger = New-ScheduledTaskTrigger -AtLogOn -User $userId
            $principal = New-ScheduledTaskPrincipal -UserId $userId -LogonType Interactive -RunLevel Highest
            Register-ScheduledTask -TaskName '{{EscapePowerShellLiteral(TaskName)}}' -Action $action -Trigger $trigger -Principal $principal -Description '{{EscapePowerShellLiteral(description)}}' -Force | Out-Null
            """;

        RunPowerShell(script);
    }

    private static void Unregister()
    {
        var script = $$"""
            $task = Get-ScheduledTask -TaskName '{{EscapePowerShellLiteral(TaskName)}}' -ErrorAction SilentlyContinue
            if ($null -ne $task) {
                Unregister-ScheduledTask -TaskName '{{EscapePowerShellLiteral(TaskName)}}' -Confirm:$false
            }
            """;

        RunPowerShell(script, throwOnFailure: false);
    }

    private static ProcessResult RunPowerShell(string script, bool throwOnFailure = true)
    {
        using var process = new Process
        {
            StartInfo = new ProcessStartInfo
            {
                FileName = "powershell.exe",
                UseShellExecute = false,
                RedirectStandardOutput = true,
                RedirectStandardError = true,
                CreateNoWindow = true,
            },
        };

        process.StartInfo.ArgumentList.Add("-NoProfile");
        process.StartInfo.ArgumentList.Add("-NonInteractive");
        process.StartInfo.ArgumentList.Add("-ExecutionPolicy");
        process.StartInfo.ArgumentList.Add("Bypass");
        process.StartInfo.ArgumentList.Add("-Command");
        process.StartInfo.ArgumentList.Add(script);

        process.Start();
        var standardOutput = process.StandardOutput.ReadToEnd();
        var standardError = process.StandardError.ReadToEnd();
        process.WaitForExit();

        var result = new ProcessResult(process.ExitCode, standardOutput.Trim(), standardError.Trim());
        if (throwOnFailure && result.ExitCode != 0)
        {
            throw new InvalidOperationException(
                string.IsNullOrWhiteSpace(result.Error)
                    ? "Scheduled Task islemi basarisiz oldu."
                    : result.Error);
        }

        return result;
    }

    private static string EscapePowerShellLiteral(string value)
    {
        return value.Replace("'", "''", StringComparison.Ordinal);
    }

    private static string NormalizePath(string value)
    {
        return Path.GetFullPath(value);
    }

    private readonly record struct ProcessResult(int ExitCode, string Output, string Error);
}
