using System.Text.Json;
using Aman.Core;

namespace AmanAgent;

/// <summary>One JSON object per line between the session agent (the child's tray app) and the guard service.</summary>
public sealed record AgentReport
{
    public string Kind { get; init; } = "report";  // report | unlock_code | ask_code | ask_time | pin | uninstall
    public string? ForegroundExe { get; init; }
    public string? ForegroundTitle { get; init; }
    public int IdleSeconds { get; init; }
    public List<RunningApp> Running { get; init; } = [];
    public string? Code { get; init; }
}

public sealed record GuardReply
{
    public bool Cover { get; init; }
    public string? Reason { get; init; }       // full_lock | locked | schedule | daily_limit
    public string? ScheduleKind { get; init; }
    public long LockUntil { get; init; }
    public int? Remaining { get; init; }
    public string ChildName { get; init; } = "";
    public List<string> Closed { get; init; } = [];
    public string? Message { get; init; }      // result of an action: ok | wrong | asked | network | error
    public bool Paired { get; init; } = true;
}

public static class Wire
{
    public static string Write<T>(T v) => JsonSerializer.Serialize(v, Json.Options);
    public static T? Read<T>(string? line) where T : class
    {
        if (string.IsNullOrWhiteSpace(line)) return null;
        try { return JsonSerializer.Deserialize<T>(line, Json.Options); } catch (JsonException) { return null; }
    }
}
