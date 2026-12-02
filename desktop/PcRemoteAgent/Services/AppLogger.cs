using System.Text;

namespace PcRemoteAgent.Services;

internal static class AppLogger
{
    private static readonly object Sync = new();
    private static string? _logDirectory;
    private static string? _currentLogPath;
    private static string? _currentLogFileName;
    private static DateTime _sessionStartedAt;
    private static bool _sessionFinalized;

    public static string CurrentLogPath
    {
        get
        {
            EnsureInitialized();
            return _currentLogPath!;
        }
    }

    public static string LogDirectory
    {
        get
        {
            EnsureInitialized();
            return _logDirectory!;
        }
    }

    public static void Info(string source, string message)
    {
        Write("INFO", source, message);
    }

    public static void Warn(string source, string message)
    {
        Write("WARN", source, message);
    }

    public static void Error(string source, string message, Exception? exception = null)
    {
        Write("ERROR", source, message, exception);
    }

    private static void EnsureInitialized()
    {
        if (_currentLogPath is not null && _logDirectory is not null)
        {
            return;
        }

        lock (Sync)
        {
            if (_currentLogPath is not null && _logDirectory is not null)
            {
                return;
            }

            _logDirectory = Path.Combine(
                Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData),
                "UzaktanBildirim",
                "logs");
            Directory.CreateDirectory(_logDirectory);
            _sessionStartedAt = DateTime.Now;
            _currentLogFileName = $"agent-opened-{_sessionStartedAt:yyyyMMdd-HHmmss-fff}__closed-pending.log";
            _currentLogPath = Path.Combine(_logDirectory, _currentLogFileName);
            WriteCore("INFO", "AppLogger", $"Logging session created. OpenedAt={_sessionStartedAt:yyyy-MM-dd HH:mm:ss.fff}");
        }
    }

    public static void FinalizeSession(string reason = "normal-exit")
    {
        try
        {
            EnsureInitialized();

            lock (Sync)
            {
                if (_sessionFinalized || string.IsNullOrWhiteSpace(_currentLogPath) || string.IsNullOrWhiteSpace(_logDirectory))
                {
                    return;
                }

                var closedAt = DateTime.Now;
                var closingMessage =
                    $"{closedAt:yyyy-MM-dd HH:mm:ss.fff} [INFO] [AppLogger] Logging session finalized. ClosedAt={closedAt:yyyy-MM-dd HH:mm:ss.fff}; Reason={reason}{Environment.NewLine}";
                File.AppendAllText(_currentLogPath!, closingMessage, new UTF8Encoding(encoderShouldEmitUTF8Identifier: false));

                var finalizedFileName =
                    $"agent-opened-{_sessionStartedAt:yyyyMMdd-HHmmss-fff}__closed-{closedAt:yyyyMMdd-HHmmss-fff}.log";
                var finalizedPath = Path.Combine(_logDirectory!, finalizedFileName);

                if (!string.Equals(_currentLogPath, finalizedPath, StringComparison.OrdinalIgnoreCase))
                {
                    if (File.Exists(finalizedPath))
                    {
                        finalizedPath = Path.Combine(
                            _logDirectory!,
                            $"agent-opened-{_sessionStartedAt:yyyyMMdd-HHmmss-fff}__closed-{closedAt:yyyyMMdd-HHmmss-fff}-{Guid.NewGuid():N}.log");
                    }

                    File.Move(_currentLogPath!, finalizedPath);
                    _currentLogPath = finalizedPath;
                    _currentLogFileName = Path.GetFileName(finalizedPath);
                }

                _sessionFinalized = true;
            }
        }
        catch
        {
            // Never let logger finalization crash the app.
        }
    }

    private static void Write(string level, string source, string message, Exception? exception = null)
    {
        try
        {
            EnsureInitialized();
            WriteCore(level, source, message, exception);
        }
        catch
        {
            // Never let logging crash the agent.
        }
    }

    private static void WriteCore(string level, string source, string message, Exception? exception = null)
    {
        var builder = new StringBuilder();
        builder.Append(DateTime.Now.ToString("yyyy-MM-dd HH:mm:ss.fff"));
        builder.Append(" [");
        builder.Append(level);
        builder.Append("] ");
        builder.Append('[');
        builder.Append(source);
        builder.Append("] ");
        builder.Append(message);
        builder.AppendLine();

        if (exception is not null)
        {
            builder.AppendLine(exception.ToString());
        }

        lock (Sync)
        {
            File.AppendAllText(_currentLogPath!, builder.ToString(), new UTF8Encoding(encoderShouldEmitUTF8Identifier: false));
        }
    }
}
