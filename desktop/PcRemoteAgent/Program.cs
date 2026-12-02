using PcRemoteAgent.Services;
using System.Threading;

namespace PcRemoteAgent;

static class Program
{
    private const string SingleInstanceMutexName = @"Local\UzaktanBildirim.PcRemoteAgent.SingleInstance";
    private static Mutex? _singleInstanceMutex;
    private static bool _singleInstanceLeaseHeld;

    [STAThread]
    static void Main()
    {
        _singleInstanceMutex = new Mutex(false, SingleInstanceMutexName);
        try
        {
            _singleInstanceLeaseHeld = _singleInstanceMutex.WaitOne(0, false);
        }
        catch (AbandonedMutexException)
        {
            _singleInstanceLeaseHeld = true;
        }

        if (!_singleInstanceLeaseHeld)
        {
            AppLogger.Warn("Program", "Another agent instance is already running. Exiting duplicate launch.");
            AppLogger.FinalizeSession("duplicate-instance-blocked");
            _singleInstanceMutex.Dispose();
            _singleInstanceMutex = null;
            return;
        }

        AppLogger.Info("Program", $"Agent starting. Version={typeof(Program).Assembly.GetName().Version}");
        Application.ApplicationExit += (_, _) => AppLogger.FinalizeSession("application-exit");
        AppDomain.CurrentDomain.ProcessExit += (_, _) => AppLogger.FinalizeSession("process-exit");
        Application.ThreadException += (_, exceptionEventArgs) =>
        {
            AppLogger.Error("Program", "Unhandled UI thread exception.", exceptionEventArgs.Exception);
            AppLogger.FinalizeSession("ui-thread-exception");
        };
        AppDomain.CurrentDomain.UnhandledException += (_, eventArgs) =>
        {
            AppLogger.Error("Program", "Unhandled AppDomain exception.", eventArgs.ExceptionObject as Exception);
            AppLogger.FinalizeSession("appdomain-unhandled-exception");
        };
        TaskScheduler.UnobservedTaskException += (_, eventArgs) =>
        {
            AppLogger.Error("Program", "Unobserved task exception.", eventArgs.Exception);
            AppLogger.FinalizeSession("unobserved-task-exception");
            eventArgs.SetObserved();
        };

        try
        {
            ApplicationConfiguration.Initialize();
            Application.Run(new Form1());
        }
        finally
        {
            if (_singleInstanceLeaseHeld && _singleInstanceMutex is not null)
            {
                _singleInstanceMutex.ReleaseMutex();
                _singleInstanceLeaseHeld = false;
            }

            _singleInstanceMutex?.Dispose();
            _singleInstanceMutex = null;
        }
    }
}
