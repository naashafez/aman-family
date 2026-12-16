using System.Text.Json;
using System.Text.Json.Serialization;

namespace Aman.Core;

/// <summary>The same rules the phone gets (server/aman/schemas.py: Policy). Unknown fields are ignored.</summary>
public sealed record Policy
{
    public int? DailyLimitMinutes { get; init; }
    public int? WeekendLimitMinutes { get; init; }
    /// <summary>A limit for each weekday, Monday first; replaces the daily and weekend limits when set.</summary>
    public List<int?>? DayLimits { get; init; }
    public List<int> WeekendDays { get; init; } = [5, 6];
    public List<string> BlockedCategories { get; init; } = [];
    public List<AppRule> AppRules { get; init; } = [];
    public List<string> AlwaysAllowed { get; init; } = [];
    public List<Schedule> Schedules { get; init; } = [];
    public long? LockUntil { get; init; }
    public bool LockFull { get; init; }
    public bool Paused { get; init; }
    public bool SharedLimit { get; init; } = true;
    public WebPolicy Web { get; init; } = new();
}

public sealed record Schedule
{
    public string Id { get; init; } = "";
    public string Kind { get; init; } = "custom";  // bedtime | study | exam | custom
    public string Name { get; init; } = "";
    public List<int> Days { get; init; } = [1, 2, 3, 4, 5, 6, 7];
    public string Start { get; init; } = "00:00";
    public string End { get; init; } = "00:00";
    public bool Enabled { get; init; } = true;
    public List<string> AllowedPackages { get; init; } = [];
}

public sealed record AppRule
{
    public string Package { get; init; } = "";
    public string Mode { get; init; } = "allow";  // allow | block | limit
    public int? LimitMinutes { get; init; }
}

public sealed record Grant
{
    public int Minutes { get; init; }
    public string? Package { get; init; }
}

public sealed record ChildRef
{
    public string Id { get; init; } = "";
    public string Name { get; init; } = "";
}

public sealed record TimeRequest
{
    public string Id { get; init; } = "";
    public string Kind { get; init; } = "";
    public string Status { get; init; } = "";
}

public sealed record DeviceState
{
    public ChildRef Child { get; init; } = new();
    public int PolicyVersion { get; init; }
    public Policy Policy { get; init; } = new();
    public string? PinHash { get; init; }
    public string Day { get; init; } = "";
    public List<Grant> Grants { get; init; } = [];
    public List<TimeRequest> Requests { get; init; } = [];
    public long ServerTime { get; init; }
    public int OtherMinutes { get; init; }
}

public sealed record PairResponse
{
    public string Token { get; init; } = "";
    public string DeviceId { get; init; } = "";
    public ChildRef Child { get; init; } = new();
}

public sealed record AppInfo(string Package, string Label, string Category, bool System = false);
public sealed record AppUsage(string Package, string Label, int Minutes, string Category);
public sealed record UsageUpload(string Day, int TotalMinutes, List<AppUsage> Apps, int BlockedAttempts);

public sealed record DeviceHealth
{
    public bool Accessibility { get; init; }   // on Windows: the guard service is running
    public bool UsageAccess { get; init; }     // the session agent reports the active app
    public bool Vpn { get; init; }             // web filter (hosts file, browser policies, family DNS)
    public bool DeviceAdmin { get; init; }     // installed for all users, removal needs an administrator
    public bool Notifications { get; init; } = true;
    public bool BatteryOptimizationIgnored { get; init; } = true;
    public int? Battery { get; init; }
    public string AppVersion { get; init; } = "";
    public string Timezone { get; init; } = "UTC";
}

public static class Json
{
    public static readonly JsonSerializerOptions Options = new()
    {
        PropertyNamingPolicy = JsonNamingPolicy.SnakeCaseLower,
        DefaultIgnoreCondition = JsonIgnoreCondition.Never,
        PropertyNameCaseInsensitive = true,
        WriteIndented = false,
    };
}
