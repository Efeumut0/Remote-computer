using System.Reflection;

// Invoke only the classifier. Never construct CommandExecutor or call launch/inspect/icon APIs.
var assembly = Assembly.Load("PcRemoteAgent");
var executor = assembly.GetType("PcRemoteAgent.Services.CommandExecutor", throwOnError: true)!;
var classify = executor.GetMethod("NormalizeShortcutType", BindingFlags.Static | BindingFlags.NonPublic)!;
var tests = new (string Type, string Target, string Expected)[]
{
    ("auto", "https://example.invalid/path", "url"),
    ("auto", "example.com", "url"),
    ("auto", "example.org/path", "url"),
    ("auto", @"C:\desktop-test-missing\document.txt", "application"),
    ("auto", @"\\desktop-test-server\share\document.txt", "application"),
    ("auto", @"C:\desktop-test-missing\tool.EXE", "application"),
    ("auto", "\"C:\\desktop-test-missing\\my tool.exe\"", "application"),
    ("auto", @"\\desktop-test-server\share\tool.lnk", "application"),
    ("auto", @"shell:AppsFolder\Vendor.App_abc!App", "store-app"),
    ("auto", "ms-settings:display", "url"),
    ("auto", "mailto:test@example.invalid", "url"),
    ("auto", "file:///C:/desktop-test-missing/document.txt", "url"),
    ("auto", "", "application"),
    ("APP", "tool-name", "application"),
    (" uwp ", "Vendor.App_abc!App", "store-app"),
    ("directory", @"C:\desktop-test-missing", "folder"),
    ("browser", "example.com", "url"),
    ("command", "echo test", "cmd"),
    ("pwsh", "Write-Output test", "powershell"),
    ("shell", "tool-name", "run"),
    ("keyboard", "LCTRL+C", "hotkey"),
    // A known existing directory makes the filesystem-dependent branch deterministic.
    ("auto", Path.GetTempPath(), "folder"),
};
var failed = 0;
for (var i = 0; i < tests.Length; i++)
{
    var test = tests[i];
    try
    {
        var actual = (string?)classify.Invoke(null, new object[] { test.Type, test.Target });
        if (actual != test.Expected)
        {
            failed++;
            Console.WriteLine($"FAIL classifier case {i + 1}: expected {test.Expected}, got {actual}");
        }
        else Console.WriteLine($"PASS classifier case {i + 1}");
    }
    catch (Exception e)
    {
        failed++;
        Console.WriteLine($"FAIL classifier case {i + 1}: {(e.InnerException ?? e).GetType().Name}");
    }
}
Console.WriteLine($"{tests.Length - failed}/{tests.Length} passed; no apps launched");
return failed == 0 ? 0 : 1;
