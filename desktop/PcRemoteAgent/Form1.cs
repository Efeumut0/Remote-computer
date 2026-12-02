using Microsoft.Win32;
using PcRemoteAgent.Configuration;
using PcRemoteAgent.Interop;
using PcRemoteAgent.Services;
using System.Drawing.Drawing2D;

namespace PcRemoteAgent;

public partial class Form1 : Form
{
    private const int ClipboardPollIntervalMs = 1200;
    private const int LogBottomMargin = 18;
    private const int MinimumLogHeight = 88;
    private static readonly string AgentVersionText =
        typeof(Form1).Assembly.GetName().Version?.ToString() ?? "1.0.0";

    private readonly SettingsStore _settingsStore;
    private readonly AgentSettings _settings;
    private readonly AgentRuntime _runtime;
    private readonly TrayMenuForm _trayMenu;
    private readonly System.Windows.Forms.Timer _clipboardPollTimer;
    private readonly System.Windows.Forms.Timer _visibilityPollTimer;
    private bool _allowClose;
    private bool _clipboardPollInFlight;
    private bool _suppressHiddenModeCheckBox;
    private bool _appliedHiddenMode;

    public Form1()
    {
        InitializeComponent();
        ApplyBranding();
        UiLocalizer.Apply(this);
        ApplyVersionText();

        _settingsStore = new SettingsStore();
        _settings = _settingsStore.Load();

        workerUrlTextBox.Text = _settings.WorkerBaseUrl;
        autoStartCheckBox.Checked = ReadAutoStartState();
        SetHiddenModeCheckBoxChecked(AgentVisibilityService.IsHiddenModeEnabled());

        var httpClient = new HttpClient
        {
            Timeout = TimeSpan.FromSeconds(20),
        };
        var workerApiClient = new WorkerApiClient(httpClient);
        var commandExecutor = new CommandExecutor(this, _settings, workerApiClient);
        _runtime = new AgentRuntime(_settings, _settingsStore, workerApiClient, commandExecutor);
        _runtime.StateChanged += RuntimeOnStateChanged;
        _runtime.LogReceived += RuntimeOnLogReceived;
        AppendLog($"Detayli log dosyasi: {AppLogger.CurrentLogPath}");

        _trayMenu = new TrayMenuForm();
        _trayMenu.OpenRequested += (_, _) => ShowFromTray();
        _trayMenu.SettingsRequested += (_, _) => OpenSettingsFile();
        _trayMenu.RestartAsAdminRequested += async (_, _) => await RestartAsAdministratorAsync();
        _trayMenu.ExitRequested += async (_, _) => await ExitApplicationAsync();
        _trayMenu.ApplySnapshot(_runtime.Snapshot);

        _clipboardPollTimer = new System.Windows.Forms.Timer
        {
            Interval = ClipboardPollIntervalMs,
            Enabled = true,
        };
        _clipboardPollTimer.Tick += ClipboardPollTimerOnTick;

        _visibilityPollTimer = new System.Windows.Forms.Timer
        {
            Interval = 2000,
            Enabled = true,
        };
        _visibilityPollTimer.Tick += (_, _) => ApplyVisibilityMode(showWhenRestored: false);

        notifyIcon.Visible = !AgentVisibilityService.IsHiddenModeEnabled();
        _appliedHiddenMode = !notifyIcon.Visible;
        SystemEvents.PowerModeChanged += SystemEventsOnPowerModeChanged;
        SystemEvents.SessionEnding += SystemEventsOnSessionEnding;
    }

    private void ApplyVersionText()
    {
        var title = $"{UiLocalizer.T("Uzaktan Bildirim Ajan")} {AgentVersionText}";
        Text = title;
        notifyIcon.Text = title.Length <= 63 ? title : $"{UiLocalizer.T("Uzaktan Bildirim")} {AgentVersionText}";
        logsLabel.Text = $"{UiLocalizer.T("Canli kayit")} - {UiLocalizer.T("Surum")}: {AgentVersionText}";
    }

    protected override void OnShown(EventArgs e)
    {
        base.OnShown(e);
        ResizeLogListToClient();
        _runtime.Start();
        ApplyVisibilityMode(showWhenRestored: false);

        if (AgentVisibilityService.IsHiddenModeEnabled())
        {
            return;
        }

        if (!string.IsNullOrWhiteSpace(_settings.WorkerBaseUrl))
        {
            HideToTray();
        }
    }

    protected override void OnResize(EventArgs e)
    {
        base.OnResize(e);
        ResizeLogListToClient();
    }

    protected override void OnFormClosing(FormClosingEventArgs e)
    {
        if (!_allowClose)
        {
            e.Cancel = true;
            HideToTray();
            return;
        }

        base.OnFormClosing(e);
    }

    protected override void OnFormClosed(FormClosedEventArgs e)
    {
        SystemEvents.PowerModeChanged -= SystemEventsOnPowerModeChanged;
        SystemEvents.SessionEnding -= SystemEventsOnSessionEnding;
        _clipboardPollTimer.Stop();
        _clipboardPollTimer.Tick -= ClipboardPollTimerOnTick;
        _clipboardPollTimer.Dispose();
        _visibilityPollTimer.Stop();
        _visibilityPollTimer.Dispose();
        notifyIcon.Visible = false;
        _trayMenu.Dispose();
        try
        {
            _runtime.DisposeAsync().AsTask().GetAwaiter().GetResult();
        }
        catch (Exception exception)
        {
            AppLogger.Error("Form1", "Runtime disposal failed during form close.", exception);
        }
        base.OnFormClosed(e);
    }

    protected override void OnHandleCreated(EventArgs e)
    {
        base.OnHandleCreated(e);
        NativeMethods.AddClipboardFormatListener(Handle);
    }

    protected override void OnHandleDestroyed(EventArgs e)
    {
        if (IsHandleCreated)
        {
            NativeMethods.RemoveClipboardFormatListener(Handle);
        }

        base.OnHandleDestroyed(e);
    }

    protected override void WndProc(ref Message m)
    {
        if (m.Msg == NativeMethods.WM_CLIPBOARDUPDATE)
        {
            _ = HandleClipboardUpdateAsync();
        }

        base.WndProc(ref m);
    }

    private void RuntimeOnStateChanged(object? sender, AgentRuntimeSnapshot snapshot)
    {
        if (InvokeRequired)
        {
            BeginInvoke(new Action(() => ApplySnapshot(snapshot)));
            return;
        }

        ApplySnapshot(snapshot);
        _trayMenu.ApplySnapshot(snapshot);
    }

    private void RuntimeOnLogReceived(object? sender, string message)
    {
        if (InvokeRequired)
        {
            BeginInvoke(new Action(() => AppendLog(message, writeToFile: false)));
            return;
        }

        AppendLog(message, writeToFile: false);
    }

    private async Task HandleClipboardUpdateAsync()
    {
        try
        {
            await _runtime.HandleLocalClipboardChangedAsync().ConfigureAwait(false);
        }
        catch (Exception exception)
        {
            AppLogger.Error("Form1", "Clipboard monitoring failed.", exception);
            if (IsHandleCreated)
            {
                BeginInvoke(new Action(() => AppendLog($"Clipboard izleme hatasi: {exception.Message}")));
            }
        }
    }

    private async void ClipboardPollTimerOnTick(object? sender, EventArgs e)
    {
        if (_clipboardPollInFlight)
        {
            return;
        }

        _clipboardPollInFlight = true;
        try
        {
            await HandleClipboardUpdateAsync().ConfigureAwait(false);
        }
        finally
        {
            _clipboardPollInFlight = false;
        }
    }

    private async void saveWorkerUrlButton_Click(object sender, EventArgs e)
    {
        try
        {
            await _runtime.SaveWorkerBaseUrlAsync(workerUrlTextBox.Text);
            ApplyAutoStartPreference(autoStartCheckBox.Checked);
            AppendLog("Worker URL kaydedildi.");
        }
        catch (Exception exception)
        {
            AppLogger.Error("Form1", "Saving Worker URL failed.", exception);
            AppendLog($"Kaydetme hatasi: {exception.Message}");
        }
    }

    private async void refreshPairingButton_Click(object sender, EventArgs e)
    {
        try
        {
            await _runtime.RefreshPairingCodeAsync();
        }
        catch (Exception exception)
        {
            AppLogger.Error("Form1", "Refreshing pairing code failed.", exception);
            AppendLog($"Esleme kodu yenilenemedi: {exception.Message}");
        }
    }

    private async void removePairingButton_Click(object sender, EventArgs e)
    {
        if (!_runtime.Snapshot.OwnerPaired)
        {
            AppendLog("Kaldirilacak aktif bir esleme yok.");
            return;
        }

        var confirmation = MessageBox.Show(
            UiLocalizer.T("Bu bilgisayarin mevcut telefon eslemesini kaldirmak istiyor musun? Sonrasinda yeni bir esleme kodu uretilecek."),
            UiLocalizer.T("Eslemeyi Kaldir"),
            MessageBoxButtons.YesNo,
            MessageBoxIcon.Warning);

        if (confirmation != DialogResult.Yes)
        {
            return;
        }

        try
        {
            await _runtime.RemovePairingAsync();
        }
        catch (Exception exception)
        {
            AppLogger.Error("Form1", "Removing pairing failed.", exception);
            AppendLog($"Esleme kaldirilamadi: {exception.Message}");
        }
    }

    private void copyPairingCodeButton_Click(object sender, EventArgs e)
    {
        if (string.IsNullOrWhiteSpace(pairingCodeValueLabel.Text) || pairingCodeValueLabel.Text == "-")
        {
            AppendLog("Kopyalanacak esleme kodu yok.");
            return;
        }

        try
        {
            Clipboard.SetText(pairingCodeValueLabel.Text);
            AppendLog("Esleme kodu panoya kopyalandi.");
        }
        catch (Exception exception)
        {
            AppLogger.Error("Form1", "Copying pairing code to clipboard failed.", exception);
            AppendLog($"Esleme kodu kopyalanamadi: {exception.Message}");
        }
    }

    private void openSettingsButton_Click(object sender, EventArgs e)
    {
        OpenSettingsFile();
    }

    private void taskSchedulerGuideButton_Click(object sender, EventArgs e)
    {
        ShowTaskSchedulerGuideDialog();
    }

    private void notifyIcon_MouseDoubleClick(object sender, MouseEventArgs e)
    {
        ShowFromTray();
    }

    private void notifyIcon_MouseUp(object sender, MouseEventArgs e)
    {
        if (AgentVisibilityService.IsHiddenModeEnabled())
        {
            return;
        }

        if (e.Button != MouseButtons.Right)
        {
            return;
        }

        ToggleTrayMenu();
    }

    private void openWindowToolStripMenuItem_Click(object sender, EventArgs e)
    {
        ShowFromTray();
    }

    private void hiddenModeCheckBox_CheckedChanged(object sender, EventArgs e)
    {
        if (_suppressHiddenModeCheckBox)
        {
            return;
        }

        try
        {
            AgentVisibilityService.SetHiddenMode(hiddenModeCheckBox.Checked, "pc-ui");
            AppendLog(hiddenModeCheckBox.Checked
                ? "Gorunmez mod acildi. Ajan arka planda calismaya devam edecek."
                : "Gorunmez mod kapatildi.");
            ApplyVisibilityMode(showWhenRestored: false);
        }
        catch (Exception exception)
        {
            AppLogger.Error("Form1", "Gorunmez mod degistirilemedi.", exception);
            AppendLog($"Gorunmez mod degistirilemedi: {exception.Message}");
            SetHiddenModeCheckBoxChecked(AgentVisibilityService.IsHiddenModeEnabled());
        }
    }

    private async void exitToolStripMenuItem_Click(object sender, EventArgs e)
    {
        await ExitApplicationAsync();
    }

    private async void SystemEventsOnPowerModeChanged(object sender, PowerModeChangedEventArgs e)
    {
        try
        {
            await _runtime.NotifyPowerModeChangedAsync(e.Mode);
        }
        catch (Exception exception)
        {
            AppLogger.Error("Form1", "Sending power event failed.", exception);
            AppendLog($"Guc olayi gonderilemedi: {exception.Message}");
        }
    }

    private async void SystemEventsOnSessionEnding(object sender, SessionEndingEventArgs e)
    {
        try
        {
            var reason = e.Reason == SessionEndReasons.SystemShutdown ? "shutdown" : "logoff";
            await _runtime.PrepareForExitAsync(reason);
            AppendLog(reason == "shutdown" ? "Windows kapanis bildirimi gonderildi." : "Oturum kapatma bildirimi gonderildi.");
        }
        catch (Exception exception)
        {
            AppLogger.Error("Form1", "Sending session ending event failed.", exception);
            AppendLog($"Oturum bitis bildirimi gonderilemedi: {exception.Message}");
        }
    }

    private void ApplySnapshot(AgentRuntimeSnapshot snapshot)
    {
        statusValueLabel.Text = UiLocalizer.T(snapshot.StatusText);
        pcIdValueLabel.Text = string.IsNullOrWhiteSpace(snapshot.PcId) ? "-" : snapshot.PcId;
        pairingCodeValueLabel.Text = string.IsNullOrWhiteSpace(snapshot.PairingCode) ? "-" : snapshot.PairingCode;
        pairingExpiresValueLabel.Text = snapshot.PairingCodeExpiresAt?.ToLocalTime().ToString("g") ?? "-";
        lastErrorValueLabel.Text = string.IsNullOrWhiteSpace(snapshot.LastError) ? "-" : UiLocalizer.T(snapshot.LastError);
        connectionValueLabel.Text = UiLocalizer.T(snapshot.IsConnected ? "Bagli" : "Bagli degil");
        ownerStateValueLabel.Text = UiLocalizer.T(snapshot.OwnerPaired ? "Eslendi" : "Esleme bekliyor");
        refreshPairingButton.Enabled = !snapshot.OwnerPaired;
        copyPairingCodeButton.Enabled = !string.IsNullOrWhiteSpace(snapshot.PairingCode);
        removePairingButton.Enabled = snapshot.OwnerPaired;
    }

    private void AppendLog(string message, bool writeToFile = true)
    {
        if (writeToFile)
        {
            AppLogger.Info("Form1", message);
        }

        if (logsListBox.Items.Count >= 200)
        {
            logsListBox.Items.RemoveAt(0);
        }

        var localizedMessage = UiLocalizer.T(message);
        logsListBox.Items.Add(localizedMessage);
        var horizontalExtent = TextRenderer.MeasureText(localizedMessage, logsListBox.Font).Width + 24;
        if (horizontalExtent > logsListBox.HorizontalExtent)
        {
            logsListBox.HorizontalExtent = horizontalExtent;
        }

        logsListBox.TopIndex = logsListBox.Items.Count - 1;
    }

    private void ResizeLogListToClient()
    {
        if (logsListBox is null)
        {
            return;
        }

        var availableHeight = ClientSize.Height - logsListBox.Top - LogBottomMargin;
        logsListBox.Height = Math.Max(MinimumLogHeight, availableHeight);
    }

    private void HideToTray()
    {
        if (AgentVisibilityService.IsHiddenModeEnabled())
        {
            HideCompletely();
            return;
        }

        _trayMenu.Hide();
        notifyIcon.Visible = true;
        Hide();
        ShowInTaskbar = false;
    }

    private void ShowFromTray()
    {
        if (AgentVisibilityService.IsHiddenModeEnabled())
        {
            HideCompletely();
            return;
        }

        _trayMenu.Hide();
        notifyIcon.Visible = true;
        Show();
        ShowInTaskbar = true;
        WindowState = FormWindowState.Normal;
        Activate();
    }

    private void HideCompletely()
    {
        _trayMenu.Hide();
        Hide();
        ShowInTaskbar = false;
        notifyIcon.Visible = false;
    }

    private void ApplyVisibilityMode(bool showWhenRestored)
    {
        var hidden = AgentVisibilityService.IsHiddenModeEnabled();
        SetHiddenModeCheckBoxChecked(hidden);

        if (hidden)
        {
            if (!_appliedHiddenMode)
            {
                AppendLog("Gorunmez mod aktif. Tray ikonu ve pencere gizlendi.");
            }
            _appliedHiddenMode = true;
            HideCompletely();
            return;
        }

        if (_appliedHiddenMode)
        {
            AppendLog("Gorunmez mod kapandi. Ajan arayuzu tekrar kullanilabilir.");
            _appliedHiddenMode = false;
            notifyIcon.Visible = true;
            if (showWhenRestored)
            {
                ShowFromTray();
                return;
            }
        }

        notifyIcon.Visible = true;
    }

    private void SetHiddenModeCheckBoxChecked(bool hidden)
    {
        _suppressHiddenModeCheckBox = true;
        hiddenModeCheckBox.Checked = hidden;
        _suppressHiddenModeCheckBox = false;
    }

    private void ToggleTrayMenu()
    {
        if (_trayMenu.Visible)
        {
            _trayMenu.Hide();
            return;
        }

        _trayMenu.ApplySnapshot(_runtime.Snapshot);
        _trayMenu.ShowNear(Cursor.Position);
    }

    private void ShowTaskSchedulerGuideDialog()
    {
        var executablePath = Application.ExecutablePath;
        var executableDirectory = Path.GetDirectoryName(executablePath) ?? ".";
        var powerShellCommand =
            "$userId = [System.Security.Principal.WindowsIdentity]::GetCurrent().Name; " +
            $"$action = New-ScheduledTaskAction -Execute '{EscapePowerShellLiteral(executablePath)}' -WorkingDirectory '{EscapePowerShellLiteral(executableDirectory)}'; " +
            "$trigger = New-ScheduledTaskTrigger -AtLogOn -User $userId; " +
            "$principal = New-ScheduledTaskPrincipal -UserId $userId -LogonType Interactive -RunLevel Highest; " +
            "Register-ScheduledTask -TaskName 'UzaktanBildirimAgent' -Action $action -Trigger $trigger -Principal $principal " +
            "-Description 'Uzaktan Bildirim Ajan uygulamasini kullanici oturum actiginda yonetici olarak baslatir.' -Force";

        var guideText =
            "Bu uygulama requireAdministrator olarak calistigi icin klasik Startup klasoru veya basit Run kaydi yeterli olmaz. En saglam ve guncel yol, Gorev Zamanlayici uzerinden en yuksek yetkiyle bir Scheduled Task olusturmaktir.\r\n\r\n" +
            "En kolay yol:\r\n" +
            "1. Ana penceredeki 'Windows ile otomatik baslat' kutusunu isaretle.\r\n" +
            "2. 'Kaydet / Baglan' butonuna bas.\r\n" +
            "3. Uygulama senin yerine ayni scheduled task kaydini olusturur veya gunceller.\r\n\r\n" +
            "Elle GUI ile kurulum:\r\n" +
            "1. Win + R bas ve taskschd.msc yaz.\r\n" +
            "2. Sag taraftan 'Create Task' sec.\r\n" +
            "3. General sekmesi:\r\n" +
            "   - Name: UzaktanBildirimAgent\r\n" +
            "   - 'Run only when user is logged on' secili olabilir\r\n" +
            "   - 'Run with highest privileges' kutusunu isaretle\r\n" +
            "4. Triggers sekmesi:\r\n" +
            "   - 'New' de\r\n" +
            "   - Begin the task: 'At log on'\r\n" +
            "   - Istersen sadece mevcut kullanici icin ayarla\r\n" +
            "5. Actions sekmesi:\r\n" +
            "   - Action: 'Start a program'\r\n" +
            $"   - Program/script: {executablePath}\r\n" +
            $"   - Start in: {executableDirectory}\r\n" +
            "6. Kaydet ve gorevi bir kez manuel calistirarak test et.\r\n\r\n" +
            "Not:\r\n" +
            "- Eski schtasks /create komutlari bu senaryoda kolayca yanlis quote edilir.\r\n" +
            "- schtasks, bazi /ru kullanımlarinda parola isteyebilir; bu nedenle burada ScheduledTasks PowerShell cmdlet'leri daha guvenli bir yol.\r\n\r\n" +
            "PowerShell ile manuel kurulum:\r\n" +
            powerShellCommand + "\r\n\r\n" +
            "Kontrol komutu:\r\n" +
            "Get-ScheduledTask -TaskName \"UzaktanBildirimAgent\"";

        using var dialog = new Form
        {
            Text = "Gorev Zamanlayici Rehberi",
            StartPosition = FormStartPosition.CenterParent,
            FormBorderStyle = FormBorderStyle.FixedDialog,
            MaximizeBox = false,
            MinimizeBox = false,
            ClientSize = new Size(720, 470),
        };

        var guideTextBox = new TextBox
        {
            Multiline = true,
            ReadOnly = true,
            ScrollBars = ScrollBars.Vertical,
            Font = new Font("Consolas", 10F, FontStyle.Regular, GraphicsUnit.Point),
            Location = new Point(16, 16),
            Size = new Size(688, 382),
            Text = guideText,
        };

        var copyButton = new Button
        {
            Text = "PowerShell'i kopyala",
            Location = new Point(16, 414),
            Size = new Size(150, 32),
        };
        copyButton.Click += (_, _) =>
        {
            Clipboard.SetText(powerShellCommand);
            MessageBox.Show(
                UiLocalizer.T("PowerShell komutu panoya kopyalandi."),
                UiLocalizer.T("Kopyalandi"),
                MessageBoxButtons.OK,
                MessageBoxIcon.Information);
        };

        var closeButton = new Button
        {
            Text = "Kapat",
            Location = new Point(554, 414),
            Size = new Size(150, 32),
            DialogResult = DialogResult.OK,
        };

        dialog.Controls.Add(guideTextBox);
        dialog.Controls.Add(copyButton);
        dialog.Controls.Add(closeButton);
        dialog.AcceptButton = closeButton;
        BrandingAssets.ApplyTheme(dialog);

        UiLocalizer.Apply(dialog);
        dialog.ShowDialog(this);
    }

    private bool ShowFirstRunPromptDialog()
    {
        using var dialog = new Form
        {
            Text = "Ilk kullanim",
            StartPosition = FormStartPosition.CenterParent,
            FormBorderStyle = FormBorderStyle.FixedDialog,
            MaximizeBox = false,
            MinimizeBox = false,
            ShowInTaskbar = false,
            ClientSize = new Size(560, 220),
        };

        var titleLabel = new Label
        {
            AutoSize = true,
            Location = new Point(22, 22),
            Font = new Font("Segoe UI", 15F, FontStyle.Bold, GraphicsUnit.Point),
            Text = "Bu uygulamayi ilk defa mi kullaniyorsunuz?",
        };

        var descriptionLabel = new Label
        {
            Location = new Point(24, 70),
            Size = new Size(512, 56),
            Text = "Evet dersen ayrintili ilk kurulum rehberi acilacak. Hayir dersen normal sekilde devam edeceksin. Rehbere daha sonra ana penceredeki butondan yine ulasabilirsin.",
        };

        var noButton = new Button
        {
            Text = "Hayir",
            DialogResult = DialogResult.No,
            Location = new Point(24, 156),
            Size = new Size(150, 34),
        };

        var yesButton = new Button
        {
            Text = "Evet ilk defa kullaniyorum",
            DialogResult = DialogResult.Yes,
            Location = new Point(332, 156),
            Size = new Size(204, 34),
        };

        dialog.Controls.Add(titleLabel);
        dialog.Controls.Add(descriptionLabel);
        dialog.Controls.Add(noButton);
        dialog.Controls.Add(yesButton);
        dialog.AcceptButton = yesButton;
        dialog.CancelButton = noButton;
        BrandingAssets.ApplyTheme(dialog);
        UiLocalizer.Apply(dialog);

        return dialog.ShowDialog(this) == DialogResult.Yes;
    }

    private void ShowGettingStartedGuideDialog()
    {
        using var dialog = new Form
        {
            Text = "Ilk Kurulum Rehberi",
            StartPosition = FormStartPosition.CenterParent,
            FormBorderStyle = FormBorderStyle.Sizable,
            MaximizeBox = true,
            MinimizeBox = false,
            ClientSize = new Size(860, 660),
            MinimumSize = new Size(760, 580),
        };

        var version = typeof(Form1).Assembly.GetName().Version!;
        var guideFileName = UiLocalizer.IsEnglishEnabled
            ? $"{version.Major}.{version.Minor}-RELEASE-NOTES.md"
            : $"{version.Major}.{version.Minor}-NOTLAR.md";
        var guideTextFile = Path.GetFullPath(Path.Combine(AppContext.BaseDirectory, "..", guideFileName));

        var guideTextBox = new RichTextBox
        {
            Location = new Point(16, 16),
            Size = new Size(828, 578),
            ReadOnly = true,
            DetectUrls = false,
            BorderStyle = BorderStyle.FixedSingle,
            BackColor = BrandingAssets.SurfaceColor,
            ForeColor = BrandingAssets.TextPrimaryColor,
            Font = new Font("Segoe UI", 10F, FontStyle.Regular, GraphicsUnit.Point),
            Anchor = AnchorStyles.Top | AnchorStyles.Bottom | AnchorStyles.Left | AnchorStyles.Right,
        };

        if (File.Exists(guideTextFile))
        {
            guideTextBox.Text = File.ReadAllText(guideTextFile);
        }
        else
        {
            AppendGuideIntro(guideTextBox);
            foreach (var section in GettingStartedGuide.Sections)
            {
                AppendGuideSection(guideTextBox, section);
            }
        }

        var closeButton = new Button
        {
            Text = "Kapat",
            Location = new Point(694, 609),
            Size = new Size(150, 34),
            Anchor = AnchorStyles.Right | AnchorStyles.Bottom,
            DialogResult = DialogResult.OK,
        };

        dialog.Controls.Add(guideTextBox);
        dialog.Controls.Add(closeButton);
        dialog.AcceptButton = closeButton;
        BrandingAssets.ApplyTheme(dialog);
        guideTextBox.BackColor = BrandingAssets.SurfaceColor;
        guideTextBox.ForeColor = BrandingAssets.TextPrimaryColor;

        UiLocalizer.Apply(dialog);
        dialog.ShowDialog(this);
    }

    private static void AppendGuideIntro(RichTextBox guideTextBox)
    {
        guideTextBox.SelectionFont = new Font("Segoe UI", 15F, FontStyle.Bold, GraphicsUnit.Point);
        guideTextBox.AppendText(UiLocalizer.T("Uzaktan Bildirim Ilk Kurulum Rehberi"));
        guideTextBox.AppendText(Environment.NewLine + Environment.NewLine);

        guideTextBox.SelectionFont = new Font("Segoe UI", 10F, FontStyle.Regular, GraphicsUnit.Point);
        guideTextBox.AppendText(
            UiLocalizer.T("Bu rehber, sistemi sifirdan kuracak bir kullaniciya yoneliktir. Asagidaki adimlar Cloudflare Worker, D1, R2, Firebase, Windows ajan ve Android uygulama akisini uctan uca anlatir.") +
            Environment.NewLine + Environment.NewLine);
    }

    private static void AppendGuideSection(RichTextBox guideTextBox, GettingStartedGuide.GuideSection section)
    {
        guideTextBox.SelectionFont = new Font("Segoe UI", 12F, FontStyle.Bold, GraphicsUnit.Point);
        guideTextBox.AppendText(UiLocalizer.T(section.Title) + Environment.NewLine);

        guideTextBox.SelectionFont = new Font("Segoe UI", 10F, FontStyle.Regular, GraphicsUnit.Point);
        foreach (var paragraph in section.Paragraphs)
        {
            guideTextBox.AppendText("• " + UiLocalizer.T(paragraph) + Environment.NewLine + Environment.NewLine);
        }
    }

    private bool ReadAutoStartState()
    {
        try
        {
            var enabled = AutoStartTaskManager.IsEnabled(Application.ExecutablePath);
            _settings.AutoStartEnabled = enabled;
            _settingsStore.Save(_settings);
            return enabled;
        }
        catch
        {
            return _settings.AutoStartEnabled;
        }
    }

    private void ApplyAutoStartPreference(bool enabled)
    {
        AutoStartTaskManager.SetEnabled(Application.ExecutablePath, enabled);
        _settings.AutoStartEnabled = enabled;
        _settingsStore.Save(_settings);
        autoStartCheckBox.Checked = enabled;
        AppendLog(enabled
            ? "Windows ile otomatik baslatma acildi."
            : "Windows ile otomatik baslatma kapatildi.");
    }

    private static string EscapePowerShellLiteral(string value)
    {
        return value.Replace("'", "''", StringComparison.Ordinal);
    }

    private void ApplyBranding()
    {
        Icon = BrandingAssets.CreateAppIcon();
        notifyIcon.Icon = BrandingAssets.CreateAppIcon(96);
        BrandingAssets.ApplyTheme(this);

        const int headerHeight = 92;
        var controlsToShift = Controls.Cast<Control>().ToArray();
        foreach (var control in controlsToShift)
        {
            control.Top += headerHeight;
        }

        ClientSize = new Size(ClientSize.Width, ClientSize.Height + headerHeight);
        MinimumSize = new Size(MinimumSize.Width, MinimumSize.Height + headerHeight);

        var headerPanel = new Panel
        {
            Dock = DockStyle.Top,
            Height = headerHeight,
            Padding = new Padding(20, 14, 20, 14),
        };
        headerPanel.Paint += (_, args) =>
        {
            using var brush = new LinearGradientBrush(
                headerPanel.ClientRectangle,
                BrandingAssets.PrimaryColor,
                BrandingAssets.SurfaceColor,
                0f);
            args.Graphics.FillRectangle(brush, headerPanel.ClientRectangle);
        };

        var logoPictureBox = new PictureBox
        {
            Size = new Size(64, 64),
            Location = new Point(18, 14),
            BackColor = Color.Transparent,
            SizeMode = PictureBoxSizeMode.Zoom,
            Image = BrandingAssets.CreateLogoBitmap(128),
        };

        var titleLabel = new Label
        {
            AutoSize = true,
            Location = new Point(96, 18),
            Font = new Font("Segoe UI", 19F, FontStyle.Bold, GraphicsUnit.Point),
            ForeColor = BrandingAssets.TextPrimaryColor,
            BackColor = Color.Transparent,
            Text = "Uzaktan Bildirim Ajan",
        };

        var subtitleLabel = new Label
        {
            AutoSize = true,
            Location = new Point(99, 55),
            Font = new Font("Segoe UI Semibold", 9F, FontStyle.Regular, GraphicsUnit.Point),
            ForeColor = BrandingAssets.TextSecondaryColor,
            BackColor = Color.Transparent,
            Text = "Mor temali, yonetici yetkili Windows kontrol ajani",
        };

        headerPanel.Controls.Add(logoPictureBox);
        headerPanel.Controls.Add(titleLabel);
        headerPanel.Controls.Add(subtitleLabel);
        Controls.Add(headerPanel);
        headerPanel.BringToFront();
    }

    private void OpenSettingsFile()
    {
        System.Diagnostics.Process.Start(new System.Diagnostics.ProcessStartInfo
        {
            FileName = _settingsStore.SettingsPath,
            UseShellExecute = true,
        });
    }

    private async Task ExitApplicationAsync()
    {
        _trayMenu.Hide();
        await _runtime.PrepareForExitAsync("agent-stop");
        _allowClose = true;
        Close();
    }

    private async Task RestartAsAdministratorAsync()
    {
        if (TrayMenuForm.IsProcessElevated())
        {
            MessageBox.Show(
                UiLocalizer.T("Ajan zaten yonetici olarak calisiyor."),
                UiLocalizer.T("Uzaktan Bildirim"),
                MessageBoxButtons.OK,
                MessageBoxIcon.Information);
            return;
        }

        var exePath = Environment.ProcessPath;
        if (string.IsNullOrWhiteSpace(exePath))
        {
            MessageBox.Show(
                UiLocalizer.T("Uygulama yolu bulunamadi, yeniden baslatilamadi."),
                UiLocalizer.T("Uzaktan Bildirim"),
                MessageBoxButtons.OK,
                MessageBoxIcon.Warning);
            return;
        }

        try
        {
            // Yeni instance'i yukseltilmis (runas) baslat; kullanici UAC'yi onaylayinca acilir.
            var startInfo = new System.Diagnostics.ProcessStartInfo
            {
                FileName = exePath,
                UseShellExecute = true,
                Verb = "runas",
                WorkingDirectory = Path.GetDirectoryName(exePath) ?? string.Empty,
            };
            System.Diagnostics.Process.Start(startInfo);
        }
        catch (System.ComponentModel.Win32Exception)
        {
            // Kullanici UAC istemini reddetti; mevcut instance devam etsin.
            return;
        }

        // Yeni yukseltilmis instance basladi; mevcut normal instance'i kapat.
        await _runtime.PrepareForExitAsync("agent-stop");
        _allowClose = true;
        Close();
    }
}


