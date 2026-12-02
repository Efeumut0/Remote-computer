using System.Drawing.Drawing2D;
using System.Runtime.InteropServices;

namespace PcRemoteAgent;

internal static class BrandingAssets
{
    private static readonly Color Background = ColorTranslator.FromHtml("#120B1F");
    private static readonly Color Surface = ColorTranslator.FromHtml("#1D1331");
    private static readonly Color SurfaceAlt = ColorTranslator.FromHtml("#261A3D");
    private static readonly Color Outline = ColorTranslator.FromHtml("#4C3A6B");
    private static readonly Color Primary = ColorTranslator.FromHtml("#8B5CF6");
    private static readonly Color PrimaryDark = ColorTranslator.FromHtml("#6D28D9");
    private static readonly Color TextPrimary = ColorTranslator.FromHtml("#F5F3FF");
    private static readonly Color TextSecondary = ColorTranslator.FromHtml("#D6CCF8");

    public static Color BackgroundColor => Background;

    public static Color SurfaceColor => Surface;

    public static Color SurfaceAltColor => SurfaceAlt;

    public static Color OutlineColor => Outline;

    public static Color PrimaryColor => Primary;

    public static Color PrimaryDarkColor => PrimaryDark;

    public static Color TextPrimaryColor => TextPrimary;

    public static Color TextSecondaryColor => TextSecondary;

    public static Bitmap CreateLogoBitmap(int size)
    {
        var bitmap = new Bitmap(size, size);
        using var graphics = Graphics.FromImage(bitmap);
        graphics.SmoothingMode = SmoothingMode.AntiAlias;
        graphics.Clear(Color.Transparent);

        var outerRect = new Rectangle(0, 0, size - 1, size - 1);
        using var backgroundBrush = new LinearGradientBrush(outerRect, Primary, PrimaryDark, 315f);
        using var path = CreateRoundedRectanglePath(outerRect, Math.Max(14, size / 5f));
        graphics.FillPath(backgroundBrush, path);

        var panelRect = new Rectangle(size / 6, size / 6, (int)(size * 0.5), (int)(size * 0.38));
        using var panelBrush = new SolidBrush(TextPrimary);
        using var panelPath = CreateRoundedRectanglePath(panelRect, Math.Max(8, size / 12f));
        graphics.FillPath(panelBrush, panelPath);

        var screenRect = Rectangle.Inflate(panelRect, -(size / 18), -(size / 18));
        using var screenBrush = new SolidBrush(SurfaceAlt);
        using var screenPath = CreateRoundedRectanglePath(screenRect, Math.Max(6, size / 18f));
        graphics.FillPath(screenBrush, screenPath);

        var standStemRect = new Rectangle(
            panelRect.Left + panelRect.Width / 2 - size / 20,
            panelRect.Bottom + size / 38,
            size / 10,
            size / 10);
        using var standStemBrush = new SolidBrush(TextPrimary);
        graphics.FillRectangle(standStemBrush, standStemRect);

        var standBaseRect = new Rectangle(
            panelRect.Left + panelRect.Width / 2 - size / 6,
            standStemRect.Bottom - size / 30,
            size / 3,
            size / 14);
        using var standBasePath = CreateRoundedRectanglePath(standBaseRect, size / 20f);
        graphics.FillPath(standStemBrush, standBasePath);

        var phoneRect = new Rectangle((int)(size * 0.55), size / 4, (int)(size * 0.22), (int)(size * 0.42));
        using var phonePath = CreateRoundedRectanglePath(phoneRect, Math.Max(10, size / 14f));
        using var phoneBrush = new SolidBrush(Color.FromArgb(237, 233, 254));
        graphics.FillPath(phoneBrush, phonePath);
        using var phonePen = new Pen(PrimaryDark, Math.Max(2f, size / 22f));
        graphics.DrawPath(phonePen, phonePath);

        var phoneTopBarRect = new Rectangle(phoneRect.Left + size / 20, phoneRect.Top + size / 16, phoneRect.Width - size / 10, size / 24);
        using var topBarBrush = new SolidBrush(PrimaryDark);
        using var topBarPath = CreateRoundedRectanglePath(phoneTopBarRect, size / 32f);
        graphics.FillPath(topBarBrush, topBarPath);

        var pulseSize = size / 7;
        var pulseRect = new Rectangle(
            phoneRect.Left + phoneRect.Width / 2 - pulseSize / 2,
            phoneRect.Top + (int)(phoneRect.Height * 0.55) - pulseSize / 2,
            pulseSize,
            pulseSize);
        using var pulseBrush = new SolidBrush(PurpleAccent());
        graphics.FillEllipse(pulseBrush, pulseRect);

        return bitmap;
    }

    public static Icon CreateAppIcon(int size = 128)
    {
        using var bitmap = CreateLogoBitmap(size);
        var iconHandle = bitmap.GetHicon();
        try
        {
            using var icon = Icon.FromHandle(iconHandle);
            return (Icon)icon.Clone();
        }
        finally
        {
            DestroyIcon(iconHandle);
        }
    }

    public static void ApplyTheme(Control root)
    {
        root.BackColor = Background;
        root.ForeColor = TextPrimary;
        root.Font = new Font("Segoe UI Semibold", 9.5F, FontStyle.Regular, GraphicsUnit.Point);
        ApplyThemeRecursive(root);
    }

    private static void ApplyThemeRecursive(Control control)
    {
        foreach (Control child in control.Controls)
        {
            switch (child)
            {
                case Button button:
                    button.FlatStyle = FlatStyle.Flat;
                    button.FlatAppearance.BorderColor = Outline;
                    button.FlatAppearance.BorderSize = 1;
                    button.BackColor = SurfaceAlt;
                    button.ForeColor = TextPrimary;
                    button.Font = new Font("Segoe UI Semibold", 9F, FontStyle.Regular, GraphicsUnit.Point);
                    break;
                case TextBox textBox:
                    textBox.BackColor = Surface;
                    textBox.ForeColor = TextPrimary;
                    textBox.BorderStyle = BorderStyle.FixedSingle;
                    break;
                case ListBox listBox:
                    listBox.BackColor = Surface;
                    listBox.ForeColor = TextPrimary;
                    listBox.BorderStyle = BorderStyle.FixedSingle;
                    break;
                case GroupBox groupBox:
                    groupBox.ForeColor = TextPrimary;
                    groupBox.BackColor = Surface;
                    break;
                case Label label:
                    label.ForeColor = TextPrimary;
                    label.BackColor = Color.Transparent;
                    break;
                case CheckBox checkBox:
                    checkBox.ForeColor = TextPrimary;
                    checkBox.BackColor = Color.Transparent;
                    break;
                case Panel panel:
                    panel.BackColor = Surface;
                    break;
            }

            ApplyThemeRecursive(child);
        }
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

    private static Color PurpleAccent() => ColorTranslator.FromHtml("#C4B5FD");

    [DllImport("user32.dll", SetLastError = true)]
    private static extern bool DestroyIcon(nint hIcon);
}
