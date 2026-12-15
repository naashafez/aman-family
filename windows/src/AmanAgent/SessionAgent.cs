using System.Diagnostics;
using System.IO.Pipes;

namespace AmanAgent;

/// <summary>
/// Runs on the child's desktop: tells the guard service which program is in front, shows the lock screen
/// when the service says so, and a tray icon with the time left. It holds no rules itself.
/// </summary>
public sealed class SessionAgent : ApplicationContext
{
    private readonly NotifyIcon _tray;
    private readonly System.Windows.Forms.Timer _timer = new() { Interval = 3000 };
    private readonly SynchronizationContext _ui;
    private LockForm? _lockForm;
    private NamedPipeClientStream? _pipe;
    private StreamReader? _reader;
    private StreamWriter? _writer;
    private readonly SemaphoreSlim _io = new(1, 1);
    private GuardReply? _last;
    private bool _warned5;
    private int _failures;

    public SessionAgent()
    {
        _ui = SynchronizationContext.Current ?? new WindowsFormsSynchronizationContext();
        var menu = new ContextMenuStrip { RightToLeft = T.Rtl ? RightToLeft.Yes : RightToLeft.No };
        menu.Items.Add(T.Get("ask_time"), null, async (_, _) => Notify(await Ask(new AgentReport { Kind = "ask_time" })));
        menu.Items.Add(new ToolStripSeparator());
        menu.Items.Add(T.Get("remove"), null, (_, _) => AskPin(T.Get("remove_confirm"), "uninstall"));
        _tray = new NotifyIcon { Icon = SystemIcons.Shield, Text = T.Get("protected_by"), Visible = true, ContextMenuStrip = menu };
        _timer.Tick += async (_, _) => await Tick();
        _timer.Start();
        _ = Tick();
    }

    private async Task Tick()
    {
        var (exe, title) = Win32.Foreground();
        var reply = await Ask(new AgentReport { ForegroundExe = exe, ForegroundTitle = title, IdleSeconds = Win32.IdleSeconds() });
        if (reply == null)
        {
            if (++_failures == 20) _tray.ShowBalloonTip(5000, T.Get("app"), T.Get("service_missing"), ToolTipIcon.Warning);
            return;
        }
        _failures = 0;
        Apply(reply);
    }

    public async Task<GuardReply?> Ask(AgentReport msg)
    {
        await _io.WaitAsync();
        try
        {
            if (_pipe is not { IsConnected: true })
            {
                _pipe?.Dispose();
                _pipe = new NamedPipeClientStream(".", Config.PipeName, PipeDirection.InOut, PipeOptions.Asynchronous);
                await _pipe.ConnectAsync(1500);
                _reader = new StreamReader(_pipe);
                _writer = new StreamWriter(_pipe) { AutoFlush = true };
            }
            await _writer!.WriteLineAsync(Wire.Write(msg));
            var line = await _reader!.ReadLineAsync().WaitAsync(TimeSpan.FromSeconds(30));
            return Wire.Read<GuardReply>(line);
        }
        catch (Exception e) when (e is IOException or TimeoutException or UnauthorizedAccessException or ObjectDisposedException)
        {
            _pipe?.Dispose(); _pipe = null;
            return null;
        }
        finally { _io.Release(); }
    }

    private void Apply(GuardReply r)
    {
        _last = r;
        _tray.Text = Trim(r.Remaining is int m ? T.Get("left", T.Minutes(m)) : T.Get("protected_by"));
        foreach (var app in r.Closed) _tray.ShowBalloonTip(4000, T.Get("app"), T.Get("closed_app", Path.GetFileNameWithoutExtension(app)), ToolTipIcon.Info);
        if (r.Remaining is <= 5 and > 0 && !_warned5) { _warned5 = true; _tray.ShowBalloonTip(8000, T.Get("app"), T.Get("five_left"), ToolTipIcon.Warning); }
        if (r.Remaining is > 5 or null) _warned5 = false;
        if (r.Cover)
        {
            if (_lockForm == null || _lockForm.IsDisposed) { _lockForm = new LockForm(this); _lockForm.Show(); }
            _lockForm.Update(r);
        }
        else if (_lockForm != null && !_lockForm.IsDisposed) { _lockForm.AllowClose(); _lockForm = null; }
    }

    private static string Trim(string s) => s.Length > 63 ? s[..63] : s;

    private void Notify(GuardReply? r)
    {
        var text = r?.Message switch { "asked" or "ok" => T.Get("asked"), "network" => T.Get("network"), "wrong" => T.Get("wrong"), _ => T.Get("network") };
        _tray.ShowBalloonTip(4000, T.Get("app"), text, ToolTipIcon.Info);
    }

    public async void AskPin(string prompt, string kind)
    {
        var pin = PinPrompt.Show(prompt);
        if (string.IsNullOrEmpty(pin)) return;
        var r = await Ask(new AgentReport { Kind = kind, Code = pin });
        if (r?.Message != "ok") Notify(r);
        else if (kind == "uninstall") { _tray.Visible = false; ExitThread(); }
    }

    protected override void Dispose(bool disposing)
    {
        if (disposing) { _timer.Dispose(); _tray.Dispose(); _pipe?.Dispose(); }
        base.Dispose(disposing);
    }

    /// <summary>Only one agent per desktop.</summary>
    public static bool AlreadyRunning() =>
        Process.GetProcessesByName("AmanAgent").Count(p => p.SessionId == Process.GetCurrentProcess().SessionId) > 1;
}

internal static class PinPrompt
{
    public static string? Show(string prompt)
    {
        using var f = new Form
        {
            Text = T.Get("parent_pin"), Width = 420, Height = 200, FormBorderStyle = FormBorderStyle.FixedDialog,
            StartPosition = FormStartPosition.CenterScreen, TopMost = true, MinimizeBox = false, MaximizeBox = false,
            RightToLeft = T.Rtl ? RightToLeft.Yes : RightToLeft.No, RightToLeftLayout = T.Rtl,
        };
        var label = new Label { Text = prompt, Left = 16, Top = 12, Width = 380, Height = 48 };
        var box = new TextBox { Left = 16, Top = 66, Width = 200, UseSystemPasswordChar = true, MaxLength = 8 };
        var ok = new Button { Text = T.Get("open"), Left = 230, Top = 64, Width = 100, DialogResult = DialogResult.OK };
        f.Controls.AddRange([label, box, ok]);
        f.AcceptButton = ok;
        return f.ShowDialog() == DialogResult.OK ? box.Text.Trim() : null;
    }
}
