using System.Diagnostics;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using Aman.Core;
using Microsoft.Win32;

namespace AmanAgent;

/// <summary>
/// Applies the website rules on Windows (runs in the SYSTEM service): the hosts file section, browser policies
/// (Chrome, Edge, Brave, Firefox: no secure-DNS bypass, SafeSearch, YouTube restricted mode, block and allow lists)
/// and, with safe browsing on, a family-safe DNS on the network adapters. Clear() undoes all of it.
/// </summary>
public static class WebGuard
{
    private static readonly string Hosts = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.System), @"drivers\etc\hosts");
    private static readonly string StateFile = Path.Combine(Config.DataDir, "web-dns.txt");  // adapters we switched to family DNS
    private static readonly string Marker = Path.Combine(Config.DataDir, "web-on");  // we changed something: Clear() has work to do
    private static readonly string[] Chromium = [@"SOFTWARE\Policies\Google\Chrome", @"SOFTWARE\Policies\Microsoft\Edge",
        @"SOFTWARE\Policies\BraveSoftware\Brave"];
    private const string Firefox = @"SOFTWARE\Policies\Mozilla\Firefox";
    private static string? _applied;
    private static DateTime _checked = DateTime.MinValue;

    /// <summary>True when the last plan was written without errors (reported to the parents as "web filter").</summary>
    public static bool Healthy { get; private set; }

    public static void Apply(WebPlan plan)
    {
        // re-check every 5 minutes even if nothing changed: a new Wi-Fi network, or an edited hosts file
        if (plan.Signature == _applied && (DateTime.Now - _checked).TotalMinutes < 5) return;
        _checked = DateTime.Now;
        if (!plan.Active && !File.Exists(Marker)) { _applied = plan.Signature; Healthy = false; return; }
        if (plan.Active) Try("marker", () => File.WriteAllText(Marker, ""));
        var ok = true;
        ok &= Try("hosts", () => WriteHosts(plan.HostsLines));
        ok &= Try("browsers", () => BrowserPolicies(plan));
        ok &= Try("dns", () => FamilyDns(plan.FamilyDns));
        if (plan.Signature != _applied) Config.Log($"web rules applied: active={plan.Active} sites={plan.Blocklist.Count} safe={plan.SafeSearch}");
        _applied = plan.Signature;
        Healthy = ok && plan.Active;
    }

    public static void Clear()
    {
        if (!File.Exists(Marker)) return;  // never touched this computer's settings
        Try("hosts", () => WriteHosts([]));
        Try("browsers", () => BrowserPolicies(WebPlan.Off));
        Try("dns", () => FamilyDns(false));
        Try("marker", () => File.Delete(Marker));
        _applied = null;
        Healthy = false;
    }

    private static bool Try(string what, Action a)
    {
        try { a(); return true; }
        catch (Exception e) { Config.Log($"web {what}: {e.Message}"); return false; }
    }

    private static void WriteHosts(List<string> lines)
    {
        var existing = File.Exists(Hosts) ? File.ReadAllText(Hosts) : "";
        var merged = WebFilter.MergeHosts(existing, lines);
        if (merged == existing) return;
        var attrs = File.Exists(Hosts) ? File.GetAttributes(Hosts) : FileAttributes.Normal;
        if (attrs.HasFlag(FileAttributes.ReadOnly)) File.SetAttributes(Hosts, attrs & ~FileAttributes.ReadOnly);
        File.WriteAllText(Hosts, merged);
        Run("ipconfig.exe", "/flushdns");
    }

    private static void BrowserPolicies(WebPlan p)
    {
        foreach (var path in Chromium)
        {
            if (!p.Active)
            {
                using var k = Registry.LocalMachine.OpenSubKey(path, writable: true);
                if (k == null) continue;
                foreach (var v in new[] { "DnsOverHttpsMode", "ForceGoogleSafeSearch", "ForceYouTubeRestrict", "ForceBingSafeSearch" })
                    k.DeleteValue(v, throwOnMissingValue: false);
                k.DeleteSubKeyTree("URLBlocklist", throwOnMissingSubKey: false);
                k.DeleteSubKeyTree("URLAllowlist", throwOnMissingSubKey: false);
                continue;
            }
            using var key = Registry.LocalMachine.CreateSubKey(path, writable: true);
            key.SetValue("DnsOverHttpsMode", "off", RegistryValueKind.String);  // secure DNS would skip the hosts file and family DNS
            if (p.SafeSearch)
            {
                key.SetValue("ForceGoogleSafeSearch", 1, RegistryValueKind.DWord);
                key.SetValue("ForceYouTubeRestrict", 2, RegistryValueKind.DWord);
                if (path.Contains("Edge")) key.SetValue("ForceBingSafeSearch", 2, RegistryValueKind.DWord);
            }
            else
            {
                foreach (var v in new[] { "ForceGoogleSafeSearch", "ForceYouTubeRestrict", "ForceBingSafeSearch" }) key.DeleteValue(v, throwOnMissingValue: false);
            }
            WriteList(key, "URLBlocklist", p.Blocklist);
            WriteList(key, "URLAllowlist", p.Allowlist);
        }
        if (p.Active)
        {
            using var doh = Registry.LocalMachine.CreateSubKey(Firefox + @"\DNSOverHTTPS", writable: true);
            doh.SetValue("Enabled", 0, RegistryValueKind.DWord);
            doh.SetValue("Locked", 1, RegistryValueKind.DWord);
        }
        else
        {
            using var ff = Registry.LocalMachine.OpenSubKey(Firefox, writable: true);
            ff?.DeleteSubKeyTree("DNSOverHTTPS", throwOnMissingSubKey: false);
        }
    }

    private static void WriteList(RegistryKey parent, string name, List<string> items)
    {
        parent.DeleteSubKeyTree(name, throwOnMissingSubKey: false);
        if (items.Count == 0) return;
        using var k = parent.CreateSubKey(name, writable: true);
        for (var i = 0; i < items.Count; i++) k.SetValue((i + 1).ToString(), items[i], RegistryValueKind.String);
    }

    /// <summary>Points the connected adapters at the family resolver; puts back the ones we changed when it is turned off.</summary>
    private static void FamilyDns(bool on)
    {
        var changed = File.Exists(StateFile) ? File.ReadAllLines(StateFile).Where(l => l.Length > 0).ToHashSet() : [];
        if (on)
        {
            foreach (var nic in NetworkInterface.GetAllNetworkInterfaces())
            {
                if (nic.OperationalStatus != OperationalStatus.Up || nic.NetworkInterfaceType is NetworkInterfaceType.Loopback
                    or NetworkInterfaceType.Tunnel) continue;
                var ip = nic.GetIPProperties();
                if (!ip.UnicastAddresses.Any(a => a.Address.AddressFamily == AddressFamily.InterNetwork)) continue;
                var current = ip.DnsAddresses.Where(a => a.AddressFamily == AddressFamily.InterNetwork).Select(a => a.ToString()).ToList();
                if (current.Count > 0 && current[0] == WebFilter.FamilyDnsServers[0]) { changed.Add(nic.Name); continue; }
                Run("netsh.exe", $"interface ipv4 set dnsservers name=\"{nic.Name}\" source=static address={WebFilter.FamilyDnsServers[0]} register=primary validate=no");
                Run("netsh.exe", $"interface ipv4 add dnsservers name=\"{nic.Name}\" address={WebFilter.FamilyDnsServers[1]} index=2 validate=no");
                changed.Add(nic.Name);
            }
            File.WriteAllLines(StateFile, changed);
        }
        else
        {
            foreach (var name in changed) Run("netsh.exe", $"interface ipv4 set dnsservers name=\"{name}\" source=dhcp");
            if (File.Exists(StateFile)) File.Delete(StateFile);
        }
    }

    private static void Run(string exe, string args)
    {
        using var p = Process.Start(new ProcessStartInfo(exe, args) { CreateNoWindow = true, UseShellExecute = false,
            RedirectStandardOutput = true, RedirectStandardError = true });
        p?.WaitForExit(15_000);
    }
}
