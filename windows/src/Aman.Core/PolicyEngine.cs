namespace Aman.Core;

public enum BlockReason { FullLock, Locked, Schedule, AppBlocked, CategoryBlocked, AppLimit, DailyLimit }

public sealed record Decision(bool Allowed, BlockReason? Reason = null, Schedule? Schedule = null, int? RemainingMinutes = null)
{
    public static readonly Decision Allow = new(true);
}

/// <summary>Everything a decision needs. Usage values are minutes of the current local day.</summary>
public sealed record EngineInput(
    Policy Policy,
    DateTime Now,              // local time
    long NowEpochMs,
    int TotalMinutesToday,     // this computer plus, with a shared allowance, the child's other devices
    IReadOnlyDictionary<string, int> AppMinutesToday,
    IReadOnlyList<Grant> Grants,
    long PinUnlockedUntilMs = 0);

/// <summary>A port of the phone's PolicyEngine (android/.../engine/PolicyEngine.kt): the same rules give the same result.</summary>
public static class PolicyEngine
{
    public static bool IsUnlocked(EngineInput i) => i.PinUnlockedUntilMs > i.NowEpochMs || i.Policy.Paused;

    /// <summary>On a computer every lock covers the whole screen: there are no calls to keep open.</summary>
    public static bool LockActive(EngineInput i) =>
        i.Policy.LockUntil is long until && until * 1000 > i.NowEpochMs && !IsUnlocked(i);

    /// <summary>Whether the screen must be covered now, whatever app is open, and why.</summary>
    public static Decision Screen(EngineInput i)
    {
        if (IsUnlocked(i)) return Decision.Allow;
        if (LockActive(i)) return new(false, i.Policy.LockFull ? BlockReason.FullLock : BlockReason.Locked);
        var s = ActiveSchedule(i.Policy.Schedules, i.Now);
        // a schedule that allows some apps blocks the others one by one; one that allows nothing covers the screen
        if (s != null && s.AllowedPackages.Count == 0) return new(false, BlockReason.Schedule, s);
        return DailyLimit(i);
    }

    /// <summary>Decide whether the program <paramref name="pkg"/> (e.g. "chrome.exe") may run.</summary>
    public static Decision Decide(EngineInput i, string pkg, string category, bool essential)
    {
        var p = i.Policy;
        if (essential) return Decision.Allow;
        if (IsUnlocked(i)) return Decision.Allow;
        if (LockActive(i)) return new(false, p.LockFull ? BlockReason.FullLock : BlockReason.Locked);
        if (p.AlwaysAllowed.Contains(pkg)) return Decision.Allow;

        var s = ActiveSchedule(p.Schedules, i.Now);
        if (s != null && !s.AllowedPackages.Contains(pkg)) return new(false, BlockReason.Schedule, s);

        var rule = p.AppRules.FirstOrDefault(r => r.Package == pkg);
        var used = i.AppMinutesToday.TryGetValue(pkg, out var u) ? u : 0;
        var appGrant = i.Grants.Where(g => g.Package == pkg).Sum(g => g.Minutes);
        if (rule?.Mode == "allow") return DailyLimit(i);
        if (rule?.Mode == "block")
            return appGrant > used ? new(true, RemainingMinutes: appGrant - used) : new(false, BlockReason.AppBlocked);
        if (p.BlockedCategories.Contains(category))
            return appGrant > used ? new(true, RemainingMinutes: appGrant - used) : new(false, BlockReason.CategoryBlocked);
        if (rule?.Mode == "limit" && rule.LimitMinutes is int limit)
        {
            var left = limit + appGrant - used;
            if (left <= 0) return new(false, BlockReason.AppLimit, RemainingMinutes: 0);
            var daily = DailyLimit(i);
            if (!daily.Allowed) return daily;
            return new(true, RemainingMinutes: Math.Min(left, daily.RemainingMinutes ?? left));
        }
        return DailyLimit(i);
    }

    public static int IsoDay(DateTime d) => d.DayOfWeek == DayOfWeek.Sunday ? 7 : (int)d.DayOfWeek;

    /// <summary>Today's limit including extra time given by a parent; null when there is no daily limit.</summary>
    public static int? TodayLimit(Policy p, DateTime now, IReadOnlyList<Grant> grants)
    {
        var baseLimit = p.DayLimits is { Count: 7 } days ? days[IsoDay(now) - 1]
            : p.WeekendDays.Contains(IsoDay(now)) && p.WeekendLimitMinutes != null ? p.WeekendLimitMinutes : p.DailyLimitMinutes;
        return baseLimit + grants.Where(g => g.Package == null).Sum(g => g.Minutes);
    }

    public static int? RemainingToday(EngineInput i) =>
        TodayLimit(i.Policy, i.Now, i.Grants) is int limit ? Math.Max(0, limit - i.TotalMinutesToday) : null;

    private static Decision DailyLimit(EngineInput i)
    {
        if (TodayLimit(i.Policy, i.Now, i.Grants) is not int limit) return Decision.Allow;
        var left = limit - i.TotalMinutesToday;
        return left <= 0 ? new(false, BlockReason.DailyLimit, RemainingMinutes: 0) : new(true, RemainingMinutes: left);
    }

    public static Schedule? ActiveSchedule(IEnumerable<Schedule> schedules, DateTime now)
    {
        string[] priority = ["exam", "bedtime", "study", "custom"];
        return schedules.Where(s => s.Enabled && IsActive(s, now))
            .OrderBy(s => Array.IndexOf(priority, s.Kind) is var x && x < 0 ? 9 : x).FirstOrDefault();
    }

    public static bool IsActive(Schedule s, DateTime now)
    {
        if (!TimeOnly.TryParse(s.Start, out var start) || !TimeOnly.TryParse(s.End, out var end)) return false;
        var t = TimeOnly.FromDateTime(now);
        var today = IsoDay(now);
        var yesterday = today == 1 ? 7 : today - 1;
        return start < end
            ? s.Days.Contains(today) && t >= start && t < end
            : (s.Days.Contains(today) && t >= start) || (s.Days.Contains(yesterday) && t < end);  // overnight
    }
}
