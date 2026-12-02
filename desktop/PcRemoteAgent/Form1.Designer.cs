namespace PcRemoteAgent;

partial class Form1
{
    private System.ComponentModel.IContainer components = null;

    private Label workerUrlLabel;
    private TextBox workerUrlTextBox;
    private Button saveWorkerUrlButton;
    private CheckBox autoStartCheckBox;
    private CheckBox hiddenModeCheckBox;
    private Button taskSchedulerGuideButton;
    private GroupBox statusGroupBox;
    private Label connectionLabel;
    private Label connectionValueLabel;
    private Label statusLabel;
    private Label statusValueLabel;
    private Label pcIdLabel;
    private Label pcIdValueLabel;
    private Label pairingCodeLabel;
    private Label pairingCodeValueLabel;
    private Label pairingExpiresLabel;
    private Label pairingExpiresValueLabel;
    private Label ownerStateLabel;
    private Label ownerStateValueLabel;
    private Label lastErrorLabel;
    private Label lastErrorValueLabel;
    private Button refreshPairingButton;
    private Button copyPairingCodeButton;
    private Button removePairingButton;
    private Button openSettingsButton;
    private ListBox logsListBox;
    private Label logsLabel;
    private NotifyIcon notifyIcon;
    private ContextMenuStrip trayMenuStrip;
    private ToolStripMenuItem openWindowToolStripMenuItem;
    private ToolStripMenuItem exitToolStripMenuItem;

    protected override void Dispose(bool disposing)
    {
        if (disposing && (components != null))
        {
            components.Dispose();
        }

        base.Dispose(disposing);
    }

    private void InitializeComponent()
    {
        components = new System.ComponentModel.Container();
        workerUrlLabel = new Label();
        workerUrlTextBox = new TextBox();
        saveWorkerUrlButton = new Button();
        autoStartCheckBox = new CheckBox();
        hiddenModeCheckBox = new CheckBox();
        taskSchedulerGuideButton = new Button();
        statusGroupBox = new GroupBox();
        lastErrorValueLabel = new Label();
        lastErrorLabel = new Label();
        ownerStateValueLabel = new Label();
        ownerStateLabel = new Label();
        pairingExpiresValueLabel = new Label();
        pairingExpiresLabel = new Label();
        pairingCodeValueLabel = new Label();
        pairingCodeLabel = new Label();
        pcIdValueLabel = new Label();
        pcIdLabel = new Label();
        statusValueLabel = new Label();
        statusLabel = new Label();
        connectionValueLabel = new Label();
        connectionLabel = new Label();
        refreshPairingButton = new Button();
        copyPairingCodeButton = new Button();
        removePairingButton = new Button();
        openSettingsButton = new Button();
        logsListBox = new ListBox();
        logsLabel = new Label();
        trayMenuStrip = new ContextMenuStrip(components);
        openWindowToolStripMenuItem = new ToolStripMenuItem();
        exitToolStripMenuItem = new ToolStripMenuItem();
        notifyIcon = new NotifyIcon(components);
        statusGroupBox.SuspendLayout();
        trayMenuStrip.SuspendLayout();
        SuspendLayout();
        // 
        // workerUrlLabel
        // 
        workerUrlLabel.AutoSize = true;
        workerUrlLabel.Location = new Point(20, 20);
        workerUrlLabel.Name = "workerUrlLabel";
        workerUrlLabel.Size = new Size(119, 20);
        workerUrlLabel.TabIndex = 0;
        workerUrlLabel.Text = "Worker URL / API";
        // 
        // workerUrlTextBox
        // 
        workerUrlTextBox.Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right;
        workerUrlTextBox.Location = new Point(20, 43);
        workerUrlTextBox.Name = "workerUrlTextBox";
        workerUrlTextBox.PlaceholderText = "https://my-worker.example.workers.dev";
        workerUrlTextBox.Size = new Size(595, 27);
        workerUrlTextBox.TabIndex = 1;
        // 
        // saveWorkerUrlButton
        // 
        saveWorkerUrlButton.Anchor = AnchorStyles.Top | AnchorStyles.Right;
        saveWorkerUrlButton.Location = new Point(628, 41);
        saveWorkerUrlButton.Name = "saveWorkerUrlButton";
        saveWorkerUrlButton.Size = new Size(140, 30);
        saveWorkerUrlButton.TabIndex = 2;
        saveWorkerUrlButton.Text = "Kaydet / Baglan";
        saveWorkerUrlButton.UseVisualStyleBackColor = true;
        saveWorkerUrlButton.Click += saveWorkerUrlButton_Click;
        // 
        // autoStartCheckBox
        // 
        autoStartCheckBox.AutoSize = true;
        autoStartCheckBox.Location = new Point(20, 79);
        autoStartCheckBox.Name = "autoStartCheckBox";
        autoStartCheckBox.Size = new Size(321, 24);
        autoStartCheckBox.TabIndex = 3;
        autoStartCheckBox.Text = "Windows ile otomatik baslat (yonetici olarak)";
        autoStartCheckBox.UseVisualStyleBackColor = true;
        // 
        // hiddenModeCheckBox
        // 
        hiddenModeCheckBox.AutoSize = true;
        hiddenModeCheckBox.Location = new Point(20, 110);
        hiddenModeCheckBox.Name = "hiddenModeCheckBox";
        hiddenModeCheckBox.Size = new Size(274, 24);
        hiddenModeCheckBox.TabIndex = 4;
        hiddenModeCheckBox.Text = "Gorunmez mod (tray ikonu dahil gizle)";
        hiddenModeCheckBox.UseVisualStyleBackColor = true;
        hiddenModeCheckBox.CheckedChanged += hiddenModeCheckBox_CheckedChanged;
        // 
        // taskSchedulerGuideButton
        // 
        taskSchedulerGuideButton.Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right;
        taskSchedulerGuideButton.Location = new Point(20, 141);
        taskSchedulerGuideButton.Name = "taskSchedulerGuideButton";
        taskSchedulerGuideButton.Size = new Size(548, 31);
        taskSchedulerGuideButton.TabIndex = 5;
        taskSchedulerGuideButton.Text = "Gorev Zamanlayici rehberi";
        taskSchedulerGuideButton.UseVisualStyleBackColor = true;
        taskSchedulerGuideButton.Click += taskSchedulerGuideButton_Click;
        // 
        // statusGroupBox
        // 
        statusGroupBox.Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right;
        statusGroupBox.Controls.Add(lastErrorValueLabel);
        statusGroupBox.Controls.Add(lastErrorLabel);
        statusGroupBox.Controls.Add(ownerStateValueLabel);
        statusGroupBox.Controls.Add(ownerStateLabel);
        statusGroupBox.Controls.Add(pairingExpiresValueLabel);
        statusGroupBox.Controls.Add(pairingExpiresLabel);
        statusGroupBox.Controls.Add(pairingCodeValueLabel);
        statusGroupBox.Controls.Add(pairingCodeLabel);
        statusGroupBox.Controls.Add(pcIdValueLabel);
        statusGroupBox.Controls.Add(pcIdLabel);
        statusGroupBox.Controls.Add(statusValueLabel);
        statusGroupBox.Controls.Add(statusLabel);
        statusGroupBox.Controls.Add(connectionValueLabel);
        statusGroupBox.Controls.Add(connectionLabel);
        statusGroupBox.Location = new Point(20, 184);
        statusGroupBox.Name = "statusGroupBox";
        statusGroupBox.Size = new Size(748, 173);
        statusGroupBox.TabIndex = 6;
        statusGroupBox.TabStop = false;
        statusGroupBox.Text = "Ajan Durumu";
        // 
        // lastErrorValueLabel
        // 
        lastErrorValueLabel.AutoEllipsis = true;
        lastErrorValueLabel.Location = new Point(517, 110);
        lastErrorValueLabel.Name = "lastErrorValueLabel";
        lastErrorValueLabel.Size = new Size(212, 50);
        lastErrorValueLabel.TabIndex = 13;
        lastErrorValueLabel.Text = "-";
        // 
        // lastErrorLabel
        // 
        lastErrorLabel.AutoSize = true;
        lastErrorLabel.Location = new Point(517, 89);
        lastErrorLabel.Name = "lastErrorLabel";
        lastErrorLabel.Size = new Size(62, 20);
        lastErrorLabel.TabIndex = 12;
        lastErrorLabel.Text = "Son hata";
        // 
        // ownerStateValueLabel
        // 
        ownerStateValueLabel.AutoSize = true;
        ownerStateValueLabel.Location = new Point(517, 52);
        ownerStateValueLabel.Name = "ownerStateValueLabel";
        ownerStateValueLabel.Size = new Size(17, 20);
        ownerStateValueLabel.TabIndex = 11;
        ownerStateValueLabel.Text = "-";
        // 
        // ownerStateLabel
        // 
        ownerStateLabel.AutoSize = true;
        ownerStateLabel.Location = new Point(517, 31);
        ownerStateLabel.Name = "ownerStateLabel";
        ownerStateLabel.Size = new Size(99, 20);
        ownerStateLabel.TabIndex = 10;
        ownerStateLabel.Text = "Esleme durumu";
        // 
        // pairingExpiresValueLabel
        // 
        pairingExpiresValueLabel.AutoSize = true;
        pairingExpiresValueLabel.Location = new Point(272, 131);
        pairingExpiresValueLabel.Name = "pairingExpiresValueLabel";
        pairingExpiresValueLabel.Size = new Size(17, 20);
        pairingExpiresValueLabel.TabIndex = 9;
        pairingExpiresValueLabel.Text = "-";
        // 
        // pairingExpiresLabel
        // 
        pairingExpiresLabel.AutoSize = true;
        pairingExpiresLabel.Location = new Point(272, 110);
        pairingExpiresLabel.Name = "pairingExpiresLabel";
        pairingExpiresLabel.Size = new Size(91, 20);
        pairingExpiresLabel.TabIndex = 8;
        pairingExpiresLabel.Text = "Kod gecerlilik";
        // 
        // pairingCodeValueLabel
        // 
        pairingCodeValueLabel.AutoSize = true;
        pairingCodeValueLabel.Font = new Font("Segoe UI", 18F, FontStyle.Bold, GraphicsUnit.Point, 162);
        pairingCodeValueLabel.Location = new Point(272, 52);
        pairingCodeValueLabel.Name = "pairingCodeValueLabel";
        pairingCodeValueLabel.Size = new Size(31, 41);
        pairingCodeValueLabel.TabIndex = 7;
        pairingCodeValueLabel.Text = "-";
        // 
        // pairingCodeLabel
        // 
        pairingCodeLabel.AutoSize = true;
        pairingCodeLabel.Location = new Point(272, 31);
        pairingCodeLabel.Name = "pairingCodeLabel";
        pairingCodeLabel.Size = new Size(87, 20);
        pairingCodeLabel.TabIndex = 6;
        pairingCodeLabel.Text = "Esleme kodu";
        // 
        // pcIdValueLabel
        // 
        pcIdValueLabel.AutoEllipsis = true;
        pcIdValueLabel.Location = new Point(21, 131);
        pcIdValueLabel.Name = "pcIdValueLabel";
        pcIdValueLabel.Size = new Size(215, 20);
        pcIdValueLabel.TabIndex = 5;
        pcIdValueLabel.Text = "-";
        // 
        // pcIdLabel
        // 
        pcIdLabel.AutoSize = true;
        pcIdLabel.Location = new Point(21, 110);
        pcIdLabel.Name = "pcIdLabel";
        pcIdLabel.Size = new Size(40, 20);
        pcIdLabel.TabIndex = 4;
        pcIdLabel.Text = "PC ID";
        // 
        // statusValueLabel
        // 
        statusValueLabel.AutoSize = true;
        statusValueLabel.Location = new Point(21, 90);
        statusValueLabel.Name = "statusValueLabel";
        statusValueLabel.Size = new Size(17, 20);
        statusValueLabel.TabIndex = 3;
        statusValueLabel.Text = "-";
        // 
        // statusLabel
        // 
        statusLabel.AutoSize = true;
        statusLabel.Location = new Point(21, 70);
        statusLabel.Name = "statusLabel";
        statusLabel.Size = new Size(45, 20);
        statusLabel.TabIndex = 2;
        statusLabel.Text = "Durum";
        // 
        // connectionValueLabel
        // 
        connectionValueLabel.AutoSize = true;
        connectionValueLabel.Location = new Point(21, 50);
        connectionValueLabel.Name = "connectionValueLabel";
        connectionValueLabel.Size = new Size(17, 20);
        connectionValueLabel.TabIndex = 1;
        connectionValueLabel.Text = "-";
        // 
        // connectionLabel
        // 
        connectionLabel.AutoSize = true;
        connectionLabel.Location = new Point(21, 30);
        connectionLabel.Name = "connectionLabel";
        connectionLabel.Size = new Size(60, 20);
        connectionLabel.TabIndex = 0;
        connectionLabel.Text = "Baglanti";
        // 
        // refreshPairingButton
        // 
        refreshPairingButton.Anchor = AnchorStyles.Top | AnchorStyles.Left;
        refreshPairingButton.Location = new Point(20, 371);
        refreshPairingButton.Name = "refreshPairingButton";
        refreshPairingButton.Size = new Size(170, 33);
        refreshPairingButton.TabIndex = 7;
        refreshPairingButton.Text = "Esleme kodunu yenile";
        refreshPairingButton.UseVisualStyleBackColor = true;
        refreshPairingButton.Click += refreshPairingButton_Click;
        // 
        // copyPairingCodeButton
        // 
        copyPairingCodeButton.Anchor = AnchorStyles.Top | AnchorStyles.Left;
        copyPairingCodeButton.Location = new Point(204, 371);
        copyPairingCodeButton.Name = "copyPairingCodeButton";
        copyPairingCodeButton.Size = new Size(170, 33);
        copyPairingCodeButton.TabIndex = 8;
        copyPairingCodeButton.Text = "Kodu kopyala";
        copyPairingCodeButton.UseVisualStyleBackColor = true;
        copyPairingCodeButton.Click += copyPairingCodeButton_Click;
        // 
        // removePairingButton
        // 
        removePairingButton.Anchor = AnchorStyles.Top | AnchorStyles.Left;
        removePairingButton.Location = new Point(388, 371);
        removePairingButton.Name = "removePairingButton";
        removePairingButton.Size = new Size(170, 33);
        removePairingButton.TabIndex = 9;
        removePairingButton.Text = "Eslemeyi kaldir";
        removePairingButton.UseVisualStyleBackColor = true;
        removePairingButton.Click += removePairingButton_Click;
        // 
        // openSettingsButton
        // 
        openSettingsButton.Anchor = AnchorStyles.Top | AnchorStyles.Right;
        openSettingsButton.Location = new Point(572, 371);
        openSettingsButton.Name = "openSettingsButton";
        openSettingsButton.Size = new Size(170, 33);
        openSettingsButton.TabIndex = 10;
        openSettingsButton.Text = "Ayar dosyasini ac";
        openSettingsButton.UseVisualStyleBackColor = true;
        openSettingsButton.Click += openSettingsButton_Click;
        // 
        // logsListBox
        // 
        logsListBox.Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right;
        logsListBox.FormattingEnabled = true;
        logsListBox.HorizontalScrollbar = true;
        logsListBox.IntegralHeight = false;
        logsListBox.Location = new Point(20, 442);
        logsListBox.Name = "logsListBox";
        logsListBox.Size = new Size(748, 134);
        logsListBox.TabIndex = 11;
        // 
        // logsLabel
        // 
        logsLabel.AutoSize = true;
        logsLabel.Location = new Point(20, 419);
        logsLabel.Name = "logsLabel";
        logsLabel.Size = new Size(66, 20);
        logsLabel.TabIndex = 10;
        logsLabel.Text = "Canli kayit";
        // 
        // trayMenuStrip
        // 
        trayMenuStrip.ImageScalingSize = new Size(20, 20);
        trayMenuStrip.Items.AddRange(new ToolStripItem[] { openWindowToolStripMenuItem, exitToolStripMenuItem });
        trayMenuStrip.Name = "trayMenuStrip";
        trayMenuStrip.Size = new Size(160, 52);
        // 
        // openWindowToolStripMenuItem
        // 
        openWindowToolStripMenuItem.Name = "openWindowToolStripMenuItem";
        openWindowToolStripMenuItem.Size = new Size(159, 24);
        openWindowToolStripMenuItem.Text = "Pencereyi ac";
        openWindowToolStripMenuItem.Click += openWindowToolStripMenuItem_Click;
        // 
        // exitToolStripMenuItem
        // 
        exitToolStripMenuItem.Name = "exitToolStripMenuItem";
        exitToolStripMenuItem.Size = new Size(159, 24);
        exitToolStripMenuItem.Text = "Cikis";
        exitToolStripMenuItem.Click += exitToolStripMenuItem_Click;
        // 
        // notifyIcon
        // 
        notifyIcon.Text = "Uzaktan Bildirim Ajan";
        notifyIcon.MouseUp += notifyIcon_MouseUp;
        notifyIcon.MouseDoubleClick += notifyIcon_MouseDoubleClick;
        // 
        // Form1
        // 
        AutoScaleDimensions = new SizeF(8F, 20F);
        AutoScaleMode = AutoScaleMode.Font;
        ClientSize = new Size(792, 596);
        Controls.Add(logsLabel);
        Controls.Add(logsListBox);
        Controls.Add(openSettingsButton);
        Controls.Add(removePairingButton);
        Controls.Add(copyPairingCodeButton);
        Controls.Add(refreshPairingButton);
        Controls.Add(statusGroupBox);
        Controls.Add(taskSchedulerGuideButton);
        Controls.Add(hiddenModeCheckBox);
        Controls.Add(autoStartCheckBox);
        Controls.Add(saveWorkerUrlButton);
        Controls.Add(workerUrlTextBox);
        Controls.Add(workerUrlLabel);
        MinimumSize = new Size(810, 590);
        Name = "Form1";
        StartPosition = FormStartPosition.CenterScreen;
        Text = "Uzaktan Bildirim Ajan";
        statusGroupBox.ResumeLayout(false);
        statusGroupBox.PerformLayout();
        trayMenuStrip.ResumeLayout(false);
        ResumeLayout(false);
        PerformLayout();
    }
}
