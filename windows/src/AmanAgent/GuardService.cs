using System.Diagnostics;
using System.IO.Pipes;
using System.Security.AccessControl;
using System.Security.Principal;
using System.ServiceProcess;
using Aman.Core;

namespace AmanAgent;

/// <summary>
/// The protection itself, running as a Windows service (SYSTEM): the child's standard account cannot stop it.
/// It keeps the rules from the server (and works offline with the last ones), counts the time, closes blocked
/// programs, and keeps the session agent (lock screen and tray) running on the child's desktop.
/// </summary>
public sealed class GuardService : ServiceBase
{
    private readonly CancellationTokenSource _stop = new();
    private Task? _main;

    public GuardService() { ServiceName = Config.ServiceName; CanStop = true; CanShutdown = true; }

    protected override void OnStart(string[] args) => _main = Task.Run(() => new GuardLoop().Run(_stop.Token));

    protected override void OnStop()
    {
        _stop.Cancel();
        try { _main?.Wait(5000); } catch (AggregateException) { }
    }

    protected override void OnShutdown() => OnStop();
}

public sealed class GuardLoop
{
    private Config.Device? _device = Config.LoadDevice();
    private ApiClient? _api;
    private readonly GuardCore _core = new(new UsageLedger(Config.LedgerFile, DateTime.Now));
    private readonly object _lock = new();
    private AgentReport? _last;
    private DateTime _lastReportAt = DateTime.MinValue;
    private DateTime _lastSync = DateTime.MinValue, _lastUsage = DateTime.MinValue, _lastHealth = DateTime.MinValue, _lastSave = DateTime.Now;
    private readonly HashSet<string> _seenApps = new(StringComparer.OrdinalIgnoreCase);
    private int _appsHash;
    private int _agentStarts;
    private bool _webHealthy;
    private DateTime _agentStartedAt = DateTime.MinValue;
    private readonly Dictionary<string, DateTime> _reported = [];
    private Verdict _verdict = new(false, null, null, [], null, 0);

    public async Task Run(CancellationToken ct)
    {
        Config.Log($"guard {Config.Version} starting, paired={_device != null}");
        if (Config.LoadState() is { } cached) _core.SetState(cached);
        if (_device == null) WebGuard.Clear(); else if (_core.State is { } st) WebGuard.Apply(WebFilter.Plan(st.Policy));
        _api = _device != null ? new ApiClient(new Uri(_device.Api), _device.Token) : null;
        _ = Task.Run(() => PipeServer(ct), ct);
        var lastTick = DateTime.Now;
        while (!ct.IsCancellationRequested)
        {
            var now = DateTime.Now;
            var dt = (now - lastTick).TotalSeconds;
            lastTick = now;
            try
            {
                if (_api != null && (now - _lastSync).TotalSeconds >= 30) { _lastSync = now; await Sync(now); }
                Step(now, dt);
            }
            catch (Exception e) { Config.Log("loop: " + e.Message); }
            try { await Task.Delay(3000, ct); } catch (TaskCanceledException) { break; }
        }
        _core.Ledger.Save();
    }

    private void Step(DateTime now, double dt)
    {
        var session = Win32.WTSGetActiveConsoleSessionId();
        var report = (now - _lastReportAt).TotalSeconds < 15 ? _last : null;
        // time counts while the child is at the keyboard; without the agent's report, while the session is open
        var active = report != null ? report.IdleSeconds < 120 : session != 0xFFFFFFFF && UserSignedIn(session);
        _core.Tick(now, report?.ForegroundExe, active, dt);
        if (report?.ForegroundExe is { } fg && AppCatalog.PackageName(fg) != null && !AppCatalog.IsEssential(fg)) _seenApps.Add(fg);

        var running = SessionProcesses(session);
        Verdict v;
        lock (_lock) v = _verdict = _core.Evaluate(now, new DateTimeOffset(now).ToUnixTimeMilliseconds(), running);
        foreach (var exe in v.CloseApps) Close(session, exe, now);

        EnsureAgent(session, now, v.CoverScreen);
        if ((now - _lastSave).TotalSeconds > 60) { _lastSave = now; _core.Ledger.Save(); }
        WriteStatus(now, v);
    }

    /// <summary>What the guard decided last, for an administrator (and the CI test) to read.</summary>
    private void WriteStatus(DateTime now, Verdict v)
    {
        try
        {
            File.WriteAllText(Path.Combine(Config.DataDir, "status.json"), Wire.Write(new
            {
                time = now.ToString("s"), paired = _device != null, child = _core.State?.Child.Name, rules = _core.State?.PolicyVersion,
                cover = v.CoverScreen, reason = v.ScreenReason?.ToString(), remaining = v.RemainingMinutes,
                used_today = _core.Ledger.TotalMinutes(now), agent = (now - _lastReportAt).TotalSeconds < 15,
            }));
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException) { }
    }

    private static bool UserSignedIn(uint session)
    {
        try { return Process.GetProcessesByName("explorer").Any(p => (uint)p.SessionId == session); } catch (InvalidOperationException) { return false; }
    }

    private static List<RunningApp> SessionProcesses(uint session)
    {
        var list = new List<RunningApp>();
        foreach (var p in Process.GetProcesses())
        {
            try
            {
                if ((uint)p.SessionId != session) continue;
                var exe = p.ProcessName + ".exe";
                // programs with a window, and games (some run without one, e.g. a launcher in the tray)
                if (p.MainWindowHandle != IntPtr.Zero || AppCatalog.Category(exe) == "game") list.Add(new RunningApp(exe, p.Id));
            }
            catch (InvalidOperationException) { }
            finally { p.Dispose(); }
        }
        return list;
    }

    private void Close(uint session, string exe, DateTime now)
    {
        var name = Path.GetFileNameWithoutExtension(exe);
        foreach (var p in Process.GetProcessesByName(name))
        {
            using (p)
            {
                if ((uint)p.SessionId != session) continue;
                try { p.Kill(entireProcessTree: true); Config.Log("closed " + exe); } catch (Exception e) when (e is InvalidOperationException or System.ComponentModel.Win32Exception) { }
            }
        }
        _core.Ledger.CountBlocked(now);
        lock (_lock) _closedRecently.Add(exe);
        Report("blocked_app", AppCatalog.PackageName(exe), "", TimeSpan.FromMinutes(10));
    }

    private readonly List<string> _closedRecently = [];

    /// <summary>The tray/lock-screen app must run on the child's desktop; if it keeps being closed during a lock, sign-in screen.</summary>
    private void EnsureAgent(uint session, DateTime now, bool cover)
    {
        if (session == 0xFFFFFFFF || !UserSignedIn(session)) return;
        var alive = Process.GetProcessesByName("AmanAgent").Any(p => (uint)p.SessionId == session && p.Id != Environment.ProcessId);
        if (alive) { if ((now - _agentStartedAt).TotalMinutes > 5) _agentStarts = 0; return; }
        if ((now - _agentStartedAt).TotalSeconds < 5) return;
        _agentStartedAt = now;
        _agentStarts++;
        try { Win32.StartInSession(session, Environment.ProcessPath ?? Config.InstalledExe, "--agent"); }
        catch (Exception e) { Config.Log("agent start: " + e.Message); }
        if (_agentStarts >= 3)
        {
            Report("tamper_attempt", null, "agent closed", TimeSpan.FromMinutes(30));
            if (cover) Win32.DisconnectSession(session);
        }
    }

    private async Task Sync(DateTime now)
    {
        try
        {
            var s = await _api!.State();
            if (s == null) return;
            var before = _core.State;
            _core.SetState(s);
            Config.SaveState(s);
            WebGuard.Apply(WebFilter.Plan(s.Policy));
            if (WebGuard.Healthy != _webHealthy) { _webHealthy = WebGuard.Healthy; _lastHealth = DateTime.MinValue; }  // tell the parents now
            if ((now - _lastUsage).TotalMinutes >= 4) { _lastUsage = now; await _api.UploadUsage(_core.UsageReport(now)); }
            var apps = _seenApps.Select(e => new AppInfo(AppCatalog.PackageName(e)!, AppCatalog.Label(e), AppCatalog.Category(e))).ToList();
            var hash = string.Join(",", apps.Select(a => a.Package).Order()).GetHashCode();
            if (apps.Count > 0 && hash != _appsHash) { await _api.UploadApps(apps); _appsHash = hash; }
            if ((now - _lastHealth).TotalMinutes >= 30)
            {
                _lastHealth = now;
                await _api.UploadHealth(new DeviceHealth
                {
                    Accessibility = true, DeviceAdmin = true, Vpn = WebGuard.Healthy,
                    // the tray app reports while someone is signed in; with nobody signed in there is nothing to track
                    UsageAccess = (now - _lastReportAt).TotalMinutes < 2 || !UserSignedIn(Win32.WTSGetActiveConsoleSessionId()),
                    AppVersion = Config.Version, Timezone = TimeZoneInfo.Local.HasIanaId ? TimeZoneInfo.Local.Id
                        : TimeZoneInfo.TryConvertWindowsIdToIanaId(TimeZoneInfo.Local.Id, out var iana) ? iana : "UTC",
                });
            }
            if (before?.PolicyVersion != s.PolicyVersion) Config.Log($"rules v{s.PolicyVersion}");
        }
        catch (ApiException e) when (e.Status == 401)
        {
            Config.Log("unlinked by a parent");
            _api = null; _device = null;
            File.Delete(Config.DeviceFile);
            WebGuard.Clear();
        }
        catch (ApiException e) { Config.Log("sync: " + e.Code); }
    }

    private void Report(string kind, string? pkg, string detail, TimeSpan every)
    {
        var key = kind + pkg;
        if (_reported.TryGetValue(key, out var t) && DateTime.Now - t < every) return;
        _reported[key] = DateTime.Now;
        if (_api != null) _ = _api.Event(kind, pkg, detail).ContinueWith(_ => { }, TaskScheduler.Default);
    }

    // ---------------------------------------------------------------- pipe to the session agent
    private async Task PipeServer(CancellationToken ct)
    {
        while (!ct.IsCancellationRequested)
        {
            try
            {
                var sec = new PipeSecurity();
                sec.AddAccessRule(new PipeAccessRule(new SecurityIdentifier(WellKnownSidType.AuthenticatedUserSid, null),
                    PipeAccessRights.ReadWrite, AccessControlType.Allow));
                sec.AddAccessRule(new PipeAccessRule(new SecurityIdentifier(WellKnownSidType.LocalSystemSid, null),
                    PipeAccessRights.FullControl, AccessControlType.Allow));
                var pipe = NamedPipeServerStreamAcl.Create(Config.PipeName, PipeDirection.InOut, NamedPipeServerStream.MaxAllowedServerInstances,
                    PipeTransmissionMode.Byte, PipeOptions.Asynchronous, 4096, 4096, sec);
                await pipe.WaitForConnectionAsync(ct);
                _ = Task.Run(() => Serve(pipe, ct), ct);
            }
            catch (OperationCanceledException) { break; }
            catch (Exception e) { Config.Log("pipe: " + e.Message); await Task.Delay(1000, ct); }
        }
    }

    private async Task Serve(NamedPipeServerStream pipe, CancellationToken ct)
    {
        using (pipe)
        using (var r = new StreamReader(pipe))
        using (var w = new StreamWriter(pipe) { AutoFlush = true })
        {
            while (!ct.IsCancellationRequested && pipe.IsConnected)
            {
                var line = await r.ReadLineAsync(ct);
                if (line == null) break;
                var msg = Wire.Read<AgentReport>(line);
                if (msg == null) continue;
                var message = await Handle(msg);
                await w.WriteLineAsync(Wire.Write(Reply(message)));
            }
        }
    }

    private async Task<string?> Handle(AgentReport m)
    {
        switch (m.Kind)
        {
            case "report":
                _last = m; _lastReportAt = DateTime.Now;
                return null;
            case "pin":
                if (!Pin.Verify(_core.State?.PinHash, m.Code ?? "")) return "wrong";
                _core.PinUnlockedUntilMs = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds() + 30 * 60_000;
                Report("pin_unlock", null, "computer", TimeSpan.Zero);
                return "ok";
            case "uninstall":
                if (!Pin.Verify(_core.State?.PinHash, m.Code ?? "")) return "wrong";
                Config.Log("removed with the parent PIN");
                _ = Task.Run(Installer.UninstallFromService);
                return "ok";
            case "unlock_code":
                if (_api == null) return "network";
                try { await _api.Unlock(m.Code ?? ""); _lastSync = DateTime.MinValue; await Sync(DateTime.Now); return "ok"; }
                catch (ApiException e) { return e.Status == 0 ? "network" : "wrong"; }
            case "ask_code":
            case "ask_time":
                if (_api == null) return "network";
                try { if (m.Kind == "ask_code") await _api.RequestUnlockCode(); else await _api.RequestTime(30); return "asked"; }
                catch (ApiException e) { return e.Status == 0 ? "network" : e.Code == "too_many_pending" ? "asked" : "error"; }
            default:
                return null;
        }
    }

    private GuardReply Reply(string? message)
    {
        Verdict v;
        List<string> closed;
        lock (_lock) { v = _verdict; closed = [.. _closedRecently]; _closedRecently.Clear(); }
        return new GuardReply
        {
            Cover = v.CoverScreen,
            Reason = v.ScreenReason switch
            {
                BlockReason.FullLock => "full_lock", BlockReason.Locked => "locked", BlockReason.Schedule => "schedule",
                BlockReason.DailyLimit => "daily_limit", null => null, _ => "locked",
            },
            ScheduleKind = v.Schedule?.Kind,
            LockUntil = v.LockUntil,
            Remaining = v.RemainingMinutes,
            ChildName = _core.State?.Child.Name ?? _device?.ChildName ?? "",
            Closed = closed,
            Message = message,
            Paired = _device != null,
        };
    }
}
