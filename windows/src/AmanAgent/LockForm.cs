namespace AmanAgent;

/// <summary>Covers every screen while the computer is locked; it cannot be closed by the child.</summary>
public sealed class LockForm : Form
{
    private readonly SessionAgent _agent;
    private readonly Label _title = new() { AutoSize = false, TextAlign = ContentAlignment.MiddleCenter, Font = new Font("Segoe UI", 28, FontStyle.Bold), ForeColor = Color.White, Height = 70 };
    private readonly Label _sub = new() { AutoSize = false, TextAlign = ContentAlignment.MiddleCenter, Font = new Font("Segoe UI", 16), ForeColor = Color.FromArgb(220, 235, 232), Height = 40 };
    private readonly Label _status = new() { AutoSize = false, TextAlign = ContentAlignment.MiddleCenter, Font = new Font("Segoe UI", 12), ForeColor = Color.White, Height = 30 };
    private readonly TextBox _code = new() { Font = new Font("Segoe UI", 18), MaxLength = 8, Width = 220, TextAlign = HorizontalAlignment.Center, PlaceholderText = "••••••" };
    private readonly System.Windows.Forms.Timer _front = new() { Interval = 1000 };
    private bool _canClose;
    private readonly List<Form> _covers = [];

    public LockForm(SessionAgent agent)
    {
        _agent = agent;
        FormBorderStyle = FormBorderStyle.None;
        ShowInTaskbar = false;
        TopMost = true;
        StartPosition = FormStartPosition.Manual;
        Bounds = Screen.PrimaryScreen!.Bounds;
        BackColor = Color.FromArgb(15, 118, 110);
        KeyPreview = true;
        RightToLeft = T.Rtl ? RightToLeft.Yes : RightToLeft.No;

        var useCode = Button(T.Get("have_code"), async () =>
        {
            var r = await _agent.Ask(new AgentReport { Kind = "unlock_code", Code = _code.Text.Trim() });
            _status.Text = r?.Message == "ok" ? "✓" : r?.Message == "network" ? T.Get("network") : T.Get("wrong");
        });
        var askCode = Button(T.Get("ask_code"), async () =>
        {
            var r = await _agent.Ask(new AgentReport { Kind = "ask_code" });
            _status.Text = r?.Message == "asked" ? T.Get("asked") : T.Get("network");
        });
        var pin = Button(T.Get("parent_pin"), () => { _agent.AskPin(T.Get("parent_pin"), "pin"); return Task.CompletedTask; });
        var panel = new FlowLayoutPanel { FlowDirection = FlowDirection.TopDown, AutoSize = true, WrapContents = false, BackColor = Color.Transparent };
        foreach (var c in new Control[] { _title, _sub, _code, useCode, askCode, pin, _status })
        {
            c.Margin = new Padding(0, 8, 0, 8);
            if (c is Label) c.Width = Math.Min(900, Width - 80);
            panel.Controls.Add(c);
        }
        Controls.Add(panel);
        Load += (_, _) =>
        {
            panel.Left = (Width - panel.PreferredSize.Width) / 2;
            panel.Top = (Height - panel.PreferredSize.Height) / 2;
            foreach (Control c in panel.Controls) c.Left = (panel.PreferredSize.Width - c.Width) / 2;
            CoverOtherScreens();
        };
        _front.Tick += (_, _) => { if (!_canClose) { TopMost = true; Activate(); } };
        _front.Start();
    }

    private Button Button(string text, Func<Task> click)
    {
        var b = new Button { Text = text, Width = 320, Height = 44, Font = new Font("Segoe UI", 12), BackColor = Color.White, ForeColor = Color.FromArgb(15, 118, 110), FlatStyle = FlatStyle.Flat };
        b.Click += async (_, _) => { b.Enabled = false; try { await click(); } finally { b.Enabled = true; } };
        return b;
    }

    private void CoverOtherScreens()
    {
        foreach (var s in Screen.AllScreens.Where(s => !s.Primary))
        {
            var f = new Form { FormBorderStyle = FormBorderStyle.None, ShowInTaskbar = false, TopMost = true, BackColor = BackColor, StartPosition = FormStartPosition.Manual, Bounds = s.Bounds };
            f.FormClosing += (_, e) => { if (!_canClose) e.Cancel = true; };
            f.Show();
            _covers.Add(f);
        }
    }

    public void Update(GuardReply r)
    {
        _title.Text = r.Reason switch
        {
            "daily_limit" => T.Get("limit"),
            "schedule" => T.Get("schedule", T.Get(r.ScheduleKind ?? "custom")),
            _ => T.Get("locked"),
        };
        _sub.Text = r.LockUntil > 0 ? T.Get("locked_until", DateTimeOffset.FromUnixTimeSeconds(r.LockUntil).ToLocalTime().ToString("HH:mm")) : r.ChildName;
    }

    public void AllowClose()
    {
        _canClose = true;
        _front.Stop();
        foreach (var f in _covers) f.Close();
        Close();
    }

    protected override void OnFormClosing(FormClosingEventArgs e)
    {
        if (!_canClose && e.CloseReason != CloseReason.WindowsShutDown) e.Cancel = true;
        base.OnFormClosing(e);
    }

    protected override bool ProcessCmdKey(ref Message msg, Keys keyData) =>
        keyData is (Keys.Alt | Keys.F4) or Keys.Escape || base.ProcessCmdKey(ref msg, keyData);
}
