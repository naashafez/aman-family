using System.Text.Json;

namespace Aman.Core;

/// <summary>
/// Seconds of active use per program for the current local day, kept in a file so a restart does not
/// give the time back. Only time with recent keyboard or mouse input counts.
/// </summary>
public sealed class UsageLedger
{
    private sealed record Data(string Day, Dictionary<string, double> Seconds, int Blocked);

    private readonly string? _path;
    private Data _d;
    private readonly object _lock = new();

    public UsageLedger(string? path, DateTime today)
    {
        _path = path;
        _d = Load(path) is { } d && d.Day == DayKey(today) ? d : new Data(DayKey(today), [], 0);
    }

    public static string DayKey(DateTime d) => d.ToString("yyyy-MM-dd");

    private static Data? Load(string? path)
    {
        try { return path != null && File.Exists(path) ? JsonSerializer.Deserialize<Data>(File.ReadAllText(path)) : null; }
        catch (Exception e) when (e is IOException or JsonException or UnauthorizedAccessException) { return null; }
    }

    public string Day { get { lock (_lock) return _d.Day; } }

    private void Roll(DateTime now)
    {
        var key = DayKey(now);
        if (_d.Day != key) _d = new Data(key, [], 0);
    }

    /// <summary>Adds <paramref name="seconds"/> of use of <paramref name="pkg"/> (null: the desktop, counted in the total only).</summary>
    public void Add(DateTime now, string? pkg, double seconds)
    {
        if (seconds <= 0 || seconds > 120) return;  // a sleep or a clock jump is not use
        lock (_lock)
        {
            Roll(now);
            var key = pkg ?? "";
            _d.Seconds[key] = (_d.Seconds.TryGetValue(key, out var s) ? s : 0) + seconds;
        }
    }

    public void CountBlocked(DateTime now) { lock (_lock) { Roll(now); _d = _d with { Blocked = _d.Blocked + 1 }; } }

    public int TotalMinutes(DateTime now) { lock (_lock) { Roll(now); return (int)(_d.Seconds.Values.Sum() / 60); } }

    public Dictionary<string, int> AppMinutes(DateTime now)
    {
        lock (_lock)
        {
            Roll(now);
            return _d.Seconds.Where(kv => kv.Key != "").ToDictionary(kv => kv.Key, kv => (int)(kv.Value / 60));
        }
    }

    public int Blocked(DateTime now) { lock (_lock) { Roll(now); return _d.Blocked; } }

    public void Save()
    {
        if (_path == null) return;
        string json;
        lock (_lock) json = JsonSerializer.Serialize(_d);
        var tmp = _path + ".tmp";
        File.WriteAllText(tmp, json);
        File.Move(tmp, _path, overwrite: true);
    }
}
