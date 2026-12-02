using System.Drawing.Drawing2D;
using PcRemoteAgent.Services;

namespace PcRemoteAgent;

internal sealed class TrayMenuForm : Form
{
    private static readonly string AgentVersionText =
        typeof(TrayMenuForm).Assembly.GetName().Version?.ToString() ?? "1.0.0";

    private readonly Panel _surfacePanel;
    private readonly Label _statusChipLabel;
    private readonly Label _statusValueLabel;
    private readonly Label _workerValueLabel;
    private readonly TrayMenuActionButton _openButton;
    private readonly TrayMenuActionButton _settingsButton;
    private readonly TrayMenuActionButton _restartAdminButton;
    private readonly TrayMenuActionButton _exitButton;
    private string _statusChipKey = "Hazir";

    public TrayMenuForm()
    {
        AutoScaleMode = AutoScaleMode.None;
        FormBorderStyle = FormBorderStyle.None;
        ShowInTaskbar = false;
        StartPosition = FormStartPosition.Manual;
        TopMost = true;
        Width = 308;
        Height = 268;
        DoubleBuffered = true;
        BackColor = BrandingAssets.BackgroundColor;
        Padding = new Padding(1);

        _surfacePanel = new Panel
        {
            Dock = DockStyle.Fill,
            Padding = new Padding(12),
        };
        _surfacePanel.Paint += SurfacePanelOnPaint;

        var headerPanel = new Panel
        {
            Dock = DockStyle.Top,
            Height = 56,
            BackColor = Color.Transparent,
        };

        var logoBox = new PictureBox
        {
            Size = new Size(36, 36),
            Location = new Point(0, 2),
            BackColor = Color.Transparent,
            SizeMode = PictureBoxSizeMode.Zoom,
            Image = BrandingAssets.CreateLogoBitmap(72),
        };

        var titleLabel = new Label
        {
            AutoSize = true,
            Location = new Point(48, 0),
            Font = new Font("Segoe UI", 12.8F, FontStyle.Bold, GraphicsUnit.Point),
            ForeColor = BrandingAssets.TextPrimaryColor,
            Text = UiLocalizer.T("Hizli menu"),
        };

        var subtitleLabel = new Label
        {
            AutoSize = true,
            Location = new Point(50, 27),
            Font = new Font("Segoe UI Semibold", 8.1F, FontStyle.Regular, GraphicsUnit.Point),
            ForeColor = BrandingAssets.TextSecondaryColor,
            Text = $"{UiLocalizer.T("Tray kontrol paneli")} - {AgentVersionText}",
        };

        headerPanel.Controls.Add(logoBox);
        headerPanel.Controls.Add(titleLabel);
        headerPanel.Controls.Add(subtitleLabel);

        var statusCard = new Panel
        {
            Dock = DockStyle.Top,
            Height = 70,
            Margin = new Padding(0, 4, 0, 8),
            BackColor = Color.Transparent,
        };
        statusCard.Paint += StatusCardOnPaint;

        _statusChipLabel = new Label
        {
            AutoSize = false,
            TextAlign = ContentAlignment.MiddleCenter,
            Font = new Font("Segoe UI", 7.8F, FontStyle.Bold, GraphicsUnit.Point),
            ForeColor = BrandingAssets.TextPrimaryColor,
            Location = new Point(14, 12),
            Size = new Size(68, 22),
            Text = UiLocalizer.T("Hazir"),
            BackColor = Color.Transparent,
        };
        _statusChipLabel.Paint += StatusChipLabelOnPaint;

        _statusValueLabel = new Label
        {
            AutoSize = true,
            Location = new Point(92, 13),
            Font = new Font("Segoe UI", 10F, FontStyle.Bold, GraphicsUnit.Point),
            ForeColor = BrandingAssets.TextPrimaryColor,
            Text = UiLocalizer.T("Hazirlaniyor"),
            BackColor = Color.Transparent,
        };

        _workerValueLabel = new Label
        {
            AutoEllipsis = true,
            Location = new Point(16, 41),
            Size = new Size(262, 18),
            Font = new Font("Segoe UI", 8F, FontStyle.Regular, GraphicsUnit.Point),
            ForeColor = BrandingAssets.TextSecondaryColor,
            Text = UiLocalizer.T("Worker URL henuz girilmedi"),
            BackColor = Color.Transparent,
        };

        statusCard.Controls.Add(_statusChipLabel);
        statusCard.Controls.Add(_statusValueLabel);
        statusCard.Controls.Add(_workerValueLabel);

        var buttonsPanel = new FlowLayoutPanel
        {
            Dock = DockStyle.Fill,
            FlowDirection = FlowDirection.TopDown,
            WrapContents = false,
            Padding = new Padding(0),
            BackColor = Color.Transparent,
        };

        _openButton = new TrayMenuActionButton(UiLocalizer.T("Pencereyi ac"), UiLocalizer.T("Ana paneli yeniden goster"));
        _settingsButton = new TrayMenuActionButton(UiLocalizer.T("Ayar dosyasini ac"), UiLocalizer.T("Kayitli config dosyasini incele"));
        _restartAdminButton = new TrayMenuActionButton(UiLocalizer.T("Yonetici olarak yeniden baslat"), UiLocalizer.T("Yukseltilmis pencerelere (AnyDesk onay vb.) tiklayabilmek icin"));
        _exitButton = new TrayMenuActionButton(UiLocalizer.T("Cikis"), UiLocalizer.T("Ajan baglantisini kapat ve cik"));

        _openButton.Click += (_, _) =>
        {
            Hide();
            OpenRequested?.Invoke(this, EventArgs.Empty);
        };
        _settingsButton.Click += (_, _) =>
        {
            Hide();
            SettingsRequested?.Invoke(this, EventArgs.Empty);
        };
        _restartAdminButton.Click += (_, _) =>
        {
            Hide();
            RestartAsAdminRequested?.Invoke(this, EventArgs.Empty);
        };
        _exitButton.Click += (_, _) =>
        {
            Hide();
            ExitRequested?.Invoke(this, EventArgs.Empty);
        };

        // Zaten yonetici olarak calisiyorsak bu butonu gosterme.
        _restartAdminButton.Visible = !IsProcessElevated();

        buttonsPanel.Controls.Add(_openButton);
        buttonsPanel.Controls.Add(_settingsButton);
        buttonsPanel.Controls.Add(_restartAdminButton);
        buttonsPanel.Controls.Add(_exitButton);

        _surfacePanel.Controls.Add(buttonsPanel);
        _surfacePanel.Controls.Add(statusCard);
        _surfacePanel.Controls.Add(headerPanel);

        Controls.Add(_surfacePanel);

        Deactivate += (_, _) => Hide();
        Resize += (_, _) => ApplyRoundedRegion();
        Shown += (_, _) => ApplyRoundedRegion();
    }

    public event EventHandler? OpenRequested;

    public event EventHandler? SettingsRequested;

    public event EventHandler? RestartAsAdminRequested;

    public event EventHandler? ExitRequested;

    internal static bool IsProcessElevated()
    {
        try
        {
            using var identity = System.Security.Principal.WindowsIdentity.GetCurrent();
            var principal = new System.Security.Principal.WindowsPrincipal(identity);
            return principal.IsInRole(System.Security.Principal.WindowsBuiltInRole.Administrator);
        }
        catch
        {
            return false;
        }
    }

    public void ApplySnapshot(AgentRuntimeSnapshot snapshot)
    {
        _statusValueLabel.Text = UiLocalizer.T(snapshot.StatusText);
        if (!string.IsNullOrWhiteSpace(snapshot.LastError))
        {
            _workerValueLabel.Text = UiLocalizer.T(snapshot.LastError);
            _workerValueLabel.ForeColor = ColorTranslator.FromHtml("#F5B7D3");
        }
        else
        {
            _workerValueLabel.Text = string.IsNullOrWhiteSpace(snapshot.WorkerBaseUrl)
                ? UiLocalizer.T("Worker URL henuz girilmedi")
                : snapshot.WorkerBaseUrl;
            _workerValueLabel.ForeColor = BrandingAssets.TextSecondaryColor;
        }

        if (!string.IsNullOrWhiteSpace(snapshot.LastError))
        {
            _statusChipKey = "Hata";
            _statusChipLabel.Text = UiLocalizer.T(_statusChipKey);
        }
        else if (snapshot.IsConnected)
        {
            _statusChipKey = "Bagli";
            _statusChipLabel.Text = UiLocalizer.T(_statusChipKey);
        }
        else if (snapshot.OwnerPaired)
        {
            _statusChipKey = "Hazir";
            _statusChipLabel.Text = UiLocalizer.T(_statusChipKey);
        }
        else
        {
            _statusChipKey = "Bekle";
            _statusChipLabel.Text = UiLocalizer.T(_statusChipKey);
        }

        _statusChipLabel.Invalidate();
        Invalidate();
    }

    public void ShowNear(Point anchorPoint)
    {
        var screenBounds = Screen.FromPoint(anchorPoint).WorkingArea;
        var x = Math.Min(anchorPoint.X - Width + 10, screenBounds.Right - Width - 8);
        x = Math.Max(screenBounds.Left + 8, x);

        var y = anchorPoint.Y - Height - 10;
        if (y < screenBounds.Top + 8)
        {
            y = Math.Min(anchorPoint.Y + 10, screenBounds.Bottom - Height - 8);
        }

        Location = new Point(x, y);

        if (!Visible)
        {
            Show();
        }

        BringToFront();
        Activate();
    }

    protected override bool ShowWithoutActivation => false;

    protected override void OnPaint(PaintEventArgs e)
    {
        base.OnPaint(e);
        using var pen = new Pen(Color.FromArgb(110, BrandingAssets.OutlineColor), 1f);
        e.Graphics.SmoothingMode = SmoothingMode.AntiAlias;
        e.Graphics.DrawPath(pen, CreateRoundedRectanglePath(new Rectangle(0, 0, Width - 2, Height - 2), 20));
    }

    protected override bool ProcessCmdKey(ref Message msg, Keys keyData)
    {
        if (keyData == Keys.Escape)
        {
            Hide();
            return true;
        }

        return base.ProcessCmdKey(ref msg, keyData);
    }

    private void ApplyRoundedRegion()
    {
        using var path = CreateRoundedRectanglePath(new Rectangle(0, 0, Width, Height), 20);
        Region = new Region(path);
    }

    private void SurfacePanelOnPaint(object? sender, PaintEventArgs e)
    {
        e.Graphics.SmoothingMode = SmoothingMode.AntiAlias;
        var rect = _surfacePanel.ClientRectangle;
        rect.Width -= 1;
        rect.Height -= 1;

        using var backgroundBrush = new LinearGradientBrush(
            rect,
            ColorTranslator.FromHtml("#2A1844"),
            BrandingAssets.SurfaceColor,
            90f);
        using var path = CreateRoundedRectanglePath(rect, 20);
        using var outlinePen = new Pen(Color.FromArgb(120, BrandingAssets.OutlineColor), 1f);
        e.Graphics.FillPath(backgroundBrush, path);
        e.Graphics.DrawPath(outlinePen, path);
    }

    private void StatusCardOnPaint(object? sender, PaintEventArgs e)
    {
        e.Graphics.SmoothingMode = SmoothingMode.AntiAlias;
        var rect = ((Control)sender!).ClientRectangle;
        rect.Width -= 1;
        rect.Height -= 1;

        using var brush = new SolidBrush(Color.FromArgb(170, BrandingAssets.SurfaceAltColor));
        using var path = CreateRoundedRectanglePath(rect, 18);
        using var pen = new Pen(Color.FromArgb(120, BrandingAssets.OutlineColor), 1f);
        e.Graphics.FillPath(brush, path);
        e.Graphics.DrawPath(pen, path);
    }

    private void StatusChipLabelOnPaint(object? sender, PaintEventArgs e)
    {
        var chipColor = _statusChipKey switch
        {
            "Bagli" => ColorTranslator.FromHtml("#16A34A"),
            "Hata" => ColorTranslator.FromHtml("#BE185D"),
            "Hazir" => BrandingAssets.PrimaryColor,
            _ => ColorTranslator.FromHtml("#6D28D9"),
        };

        e.Graphics.SmoothingMode = SmoothingMode.AntiAlias;
        var rect = new Rectangle(0, 0, _statusChipLabel.Width - 1, _statusChipLabel.Height - 1);
        using var brush = new SolidBrush(Color.FromArgb(220, chipColor));
        using var path = CreateRoundedRectanglePath(rect, 12);
        e.Graphics.FillPath(brush, path);
        TextRenderer.DrawText(
            e.Graphics,
            _statusChipLabel.Text,
            _statusChipLabel.Font,
            rect,
            BrandingAssets.TextPrimaryColor,
            TextFormatFlags.HorizontalCenter | TextFormatFlags.VerticalCenter);
    }

    private static GraphicsPath CreateRoundedRectanglePath(Rectangle rect, float radius)
    {
        var diameter = radius * 2f;
        var path = new GraphicsPath();
        path.AddArc(rect.Left, rect.Top, diameter, diameter, 180, 90);
        path.AddArc(rect.Right - diameter, rect.Top, diameter, diameter, 270, 90);
        path.AddArc(rect.Right - diameter, rect.Bottom - diameter, diameter, diameter, 0, 90);
        path.AddArc(rect.Left, rect.Bottom - diameter, diameter, diameter, 90, 90);
        path.CloseFigure();
        return path;
    }
}

internal sealed class TrayMenuActionButton : Button
{
    private readonly string _subtitle;
    private bool _hovered;
    private bool _pressed;

    public TrayMenuActionButton(string title, string subtitle)
    {
        Text = title;
        _subtitle = subtitle;
        Width = 272;
        Height = 34;
        Margin = new Padding(0, 0, 0, 8);
        Cursor = Cursors.Hand;
        FlatStyle = FlatStyle.Flat;
        FlatAppearance.BorderSize = 0;
        TabStop = false;
        BackColor = Color.Transparent;
    }

    protected override void OnResize(EventArgs e)
    {
        base.OnResize(e);
        using var path = CreateRoundedRectanglePath(new Rectangle(0, 0, Width, Height), 16);
        Region = new Region(path);
    }

    protected override void OnMouseEnter(EventArgs e)
    {
        _hovered = true;
        Invalidate();
        base.OnMouseEnter(e);
    }

    protected override void OnMouseLeave(EventArgs e)
    {
        _hovered = false;
        _pressed = false;
        Invalidate();
        base.OnMouseLeave(e);
    }

    protected override void OnMouseDown(MouseEventArgs mevent)
    {
        _pressed = true;
        Invalidate();
        base.OnMouseDown(mevent);
    }

    protected override void OnMouseUp(MouseEventArgs mevent)
    {
        _pressed = false;
        Invalidate();
        base.OnMouseUp(mevent);
    }

    protected override void OnPaint(PaintEventArgs pevent)
    {
        pevent.Graphics.SmoothingMode = SmoothingMode.AntiAlias;
        pevent.Graphics.Clear(Color.Transparent);

        var rect = new Rectangle(0, 0, Width - 1, Height - 1);
        var fillColor = _pressed
            ? Color.FromArgb(235, BrandingAssets.PrimaryDarkColor)
            : _hovered
                ? Color.FromArgb(220, BrandingAssets.PrimaryColor)
                : Color.FromArgb(185, BrandingAssets.SurfaceAltColor);

        using var fillBrush = new SolidBrush(fillColor);
        using var borderPen = new Pen(Color.FromArgb(120, BrandingAssets.OutlineColor), 1f);
        using var path = CreateRoundedRectanglePath(rect, 16);
        pevent.Graphics.FillPath(fillBrush, path);
        pevent.Graphics.DrawPath(borderPen, path);

        var titleRect = new Rectangle(16, 0, Width - 44, Height);
        var arrowRect = new Rectangle(Width - 34, 0, 20, Height);

        TextRenderer.DrawText(
            pevent.Graphics,
            Text,
            new Font("Segoe UI", 9.2F, FontStyle.Bold, GraphicsUnit.Point),
            titleRect,
            BrandingAssets.TextPrimaryColor,
            TextFormatFlags.Left | TextFormatFlags.VerticalCenter | TextFormatFlags.EndEllipsis);

        TextRenderer.DrawText(
            pevent.Graphics,
            "›",
            new Font("Segoe UI", 14F, FontStyle.Bold, GraphicsUnit.Point),
            arrowRect,
            BrandingAssets.TextPrimaryColor,
            TextFormatFlags.HorizontalCenter | TextFormatFlags.VerticalCenter);
    }

    private static GraphicsPath CreateRoundedRectanglePath(Rectangle rect, float radius)
    {
        var diameter = radius * 2f;
        var path = new GraphicsPath();
        path.AddArc(rect.Left, rect.Top, diameter, diameter, 180, 90);
        path.AddArc(rect.Right - diameter, rect.Top, diameter, diameter, 270, 90);
        path.AddArc(rect.Right - diameter, rect.Bottom - diameter, diameter, diameter, 0, 90);
        path.AddArc(rect.Left, rect.Bottom - diameter, diameter, diameter, 90, 90);
        path.CloseFigure();
        return path;
    }
}

