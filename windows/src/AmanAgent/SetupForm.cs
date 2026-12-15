using System.Diagnostics;
using Aman.Core;

namespace AmanAgent;

/// <summary>First run, by a parent: enter the pairing code; the program installs itself for all users.</summary>
public sealed class SetupForm : Form
{
    private readonly TextBox _code = new() { Width = 360, MaxLength = 9, Font = new Font("Segoe UI", 14) };
    private readonly TextBox _name = new() { Width = 360, Text = Environment.MachineName, MaxLength = 80 };
    private readonly Label _status = new() { Width = 360, Height = 60, ForeColor = Color.Firebrick };
    private readonly Button _go = new() { Text = T.Get("connect"), Width = 360, Height = 40 };

    public SetupForm()
    {
        Text = T.Get("app") + " — " + T.Get("setup_title");
        Width = 440; Height = 470;
        FormBorderStyle = FormBorderStyle.FixedDialog; MaximizeBox = false;
        StartPosition = FormStartPosition.CenterScreen;
        RightToLeft = T.Rtl ? RightToLeft.Yes : RightToLeft.No; RightToLeftLayout = T.Rtl;
        var panel = new FlowLayoutPanel { Dock = DockStyle.Fill, FlowDirection = FlowDirection.TopDown, Padding = new Padding(24), WrapContents = false };
        panel.Controls.Add(new Label { Text = T.Get("setup_title"), Font = new Font("Segoe UI", 16, FontStyle.Bold), AutoSize = true });
        panel.Controls.Add(new Label { Text = T.Get("setup_intro"), Width = 360, Height = 70 });
        panel.Controls.Add(new Label { Text = T.Get("code"), AutoSize = true });
        panel.Controls.Add(_code);
        panel.Controls.Add(new Label { Text = T.Get("device_name"), AutoSize = true });
        panel.Controls.Add(_name);
        panel.Controls.Add(_go);
        panel.Controls.Add(new Label { Text = T.Get("child_admin_warning"), Width = 360, Height = 50, ForeColor = Color.DimGray });
        panel.Controls.Add(_status);
        Controls.Add(panel);
        AcceptButton = _go;
        _go.Click += async (_, _) => await Connect();
        if (!Installer.IsAdmin()) { _status.Text = T.Get("need_admin"); _go.Enabled = false; }
    }

    private async Task Connect()
    {
        var code = new string(_code.Text.Where(char.IsAsciiDigit).ToArray());
        if (code.Length != 8) { _status.Text = T.Get("bad_code"); return; }
        _go.Enabled = false; _status.Text = "…";
        try
        {
            var api = new ApiClient(Config.ApiUrl);
            var os = Environment.OSVersion.Version.Build >= 22000 ? "Windows 11" : "Windows 10";
            var tz = TimeZoneInfo.TryConvertWindowsIdToIanaId(TimeZoneInfo.Local.Id, out var iana) ? iana : "UTC";
            var r = await api.Pair(code, _name.Text.Trim().Length > 0 ? _name.Text.Trim() : Environment.MachineName, "PC", os, Config.Version, tz)
                ?? throw new ApiException(0, "network");
            await Task.Run(() => Installer.Install(new Config.Device(Config.ApiUrl.ToString(), r.Token, r.DeviceId, r.Child.Id, r.Child.Name)));
            _status.ForeColor = Color.SeaGreen;
            _status.Text = T.Get("paired", r.Child.Name);
            MessageBox.Show(this, T.Get("paired", r.Child.Name), T.Get("app"), MessageBoxButtons.OK, MessageBoxIcon.Information);
            Close();
        }
        catch (ApiException e)
        {
            _status.Text = e.Status == 0 ? T.Get("network") : T.Get("bad_code");
            _go.Enabled = true;
        }
        catch (Exception e)
        {
            _status.Text = e.Message;
            _go.Enabled = true;
            Debug.WriteLine(e);
        }
    }
}
