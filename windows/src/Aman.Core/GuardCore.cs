namespace Aman.Core;

/// <summary>What the computer must do now.</summary>
public sealed record Verdict(
    bool CoverScreen,               // show the lock screen over everything
    BlockReason? ScreenReason,
    Schedule? Schedule,
    IReadOnlyList<string> CloseApps, // running programs to close
    int? RemainingMinutes,           // today's time left, null = unlimited
    long LockUntil);                 // epoch seconds of a parent's lock, 0 when none

/// <summary>A running program as the session agent sees it.</summary>
public sealed record RunningApp(string Exe, int Pid, string? Title = null);

/// <summary>
/// The guard's brain without any Windows API, so it is tested on every system: it counts active time,
/// keeps the last rules from the server (working offline), and decides what to cover or close.
/// </summary>
public sealed class GuardCore(UsageLedger ledger)
{
    public DeviceState? State { get; private set; }
    public long PinUnlockedUntilMs { get; set; }
    public UsageLedger Ledger { get; } = ledger;

    public void SetState(DeviceState s) => State = s;

    /// <summary>Called every few seconds with the program in front and whether the user is active.</summary>
    public void Tick(DateTime now, string? foregroundExe, bool userActive, double seconds)
    {
        if (!userActive) return;
        var pkg = foregroundExe != null && !AppCatalog.IsEssential(foregroundExe) ? AppCatalog.PackageName(foregroundExe) : null;
        Ledger.Add(now, pkg, seconds);
    }

    public EngineInput? Input(DateTime now, long nowMs)
    {
        var s = State;
        if (s == null) return null;
        var today = UsageLedger.DayKey(now);
        var grants = s.Day == today ? s.Grants : [];
        var elsewhere = s.Day == today && s.Policy.SharedLimit ? s.OtherMinutes : 0;
        return new EngineInput(s.Policy, now, nowMs, Ledger.TotalMinutes(now) + elsewhere, Ledger.AppMinutes(now), grants, PinUnlockedUntilMs);
    }

    public Verdict Evaluate(DateTime now, long nowMs, IEnumerable<RunningApp> running)
    {
        var input = Input(now, nowMs);
        if (input == null) return new Verdict(false, null, null, [], null, 0);
        var screen = PolicyEngine.Screen(input);
        var close = new List<string>();
        if (screen.Allowed)
        {
            foreach (var exe in running.Select(r => r.Exe).Distinct(StringComparer.OrdinalIgnoreCase))
            {
                var pkg = AppCatalog.PackageName(exe);
                if (pkg == null || AppCatalog.IsEssential(exe)) continue;
                var d = PolicyEngine.Decide(input, pkg, AppCatalog.Category(exe), false);
                if (!d.Allowed) close.Add(exe);
            }
        }
        var lockUntil = input.Policy.LockUntil is long l && l * 1000 > nowMs && !PolicyEngine.IsUnlocked(input) ? l : 0;
        return new Verdict(!screen.Allowed, screen.Reason, screen.Schedule, close, PolicyEngine.RemainingToday(input), lockUntil);
    }

    public UsageUpload UsageReport(DateTime now) => new(
        Ledger.Day, Math.Min(1440, Ledger.TotalMinutes(now)),
        Ledger.AppMinutes(now).Where(kv => kv.Value > 0).Take(500)
            .Select(kv => new AppUsage(kv.Key, AppCatalog.Label(kv.Key), Math.Min(1440, kv.Value), AppCatalog.Category(kv.Key))).ToList(),
        Ledger.Blocked(now));
}
