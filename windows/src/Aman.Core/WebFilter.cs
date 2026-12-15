namespace Aman.Core;

/// <summary>The website rules (server/aman/schemas.py: WebPolicy).</summary>
public sealed record WebPolicy
{
    public bool Enabled { get; init; } = true;
    public bool SafeDns { get; init; } = true;
    public List<string> BlockedCategories { get; init; } = ["adult", "gambling"];
    public List<string> BlockedDomains { get; init; } = [];
    public List<string> AllowedDomains { get; init; } = [];
}

/// <summary>What the computer should do for the website rules: hosts entries, browser policies and family DNS.</summary>
public sealed record WebPlan(bool Active, List<string> HostsLines, List<string> Blocklist, List<string> Allowlist,
                             bool SafeSearch, bool FamilyDns)
{
    public static readonly WebPlan Off = new(false, [], [], [], false, false);

    /// <summary>A short fingerprint, to apply the same plan only once.</summary>
    public string Signature => string.Join("|", Active, SafeSearch, FamilyDns, string.Join(",", HostsLines), string.Join(",", Allowlist));
}

/// <summary>
/// The same website rules as the phone's DNS filter, made for Windows: blocked sites go to 0.0.0.0 in the hosts file
/// and into the browsers' block lists; Google and YouTube are sent to their SafeSearch / restricted addresses; with
/// safe browsing on, the network adapters use a family-safe resolver (adult and malware sites blocked upstream).
/// </summary>
public static class WebFilter
{
    public const string Begin = "# AMAN FAMILY BEGIN (managed by AMAN Family, do not edit)";
    public const string End = "# AMAN FAMILY END";
    public const string SafeSearchIp = "216.239.38.120";  // Google's documented forcesafesearch / restrict.youtube.com address
    public static readonly string[] FamilyDnsServers = ["1.1.1.3", "1.0.0.3"];
    private const int MaxDomains = 1500;

    private static readonly string[] Google = ["google.com", "www.google.com"];
    private static readonly string[] YouTube = ["youtube.com", "www.youtube.com", "m.youtube.com", "youtubei.googleapis.com",
        "youtube.googleapis.com", "www.youtube-nocookie.com"];

    public static readonly Dictionary<string, string[]> Categories = new()
    {
        ["social"] = ["facebook.com", "fbcdn.net", "instagram.com", "cdninstagram.com", "tiktok.com", "tiktokv.com", "tiktokcdn.com",
            "snapchat.com", "sc-cdn.net", "x.com", "twitter.com", "twimg.com", "reddit.com", "redd.it", "tumblr.com", "pinterest.com",
            "threads.net", "discord.com", "discord.gg", "telegram.org", "web.telegram.org", "t.me", "vk.com", "likee.video", "bereal.com",
            "web.whatsapp.com"],
        ["games"] = ["roblox.com", "rbxcdn.com", "epicgames.com", "fortnite.com", "steampowered.com", "steamcommunity.com",
            "minecraft.net", "supercell.com", "pubg.com", "garena.com", "miniclip.com", "poki.com", "crazygames.com", "friv.com",
            "y8.com", "twitch.tv"],
        ["video"] = ["youtube.com", "googlevideo.com", "ytimg.com", "netflix.com", "nflxvideo.net", "shahid.mbc.net", "vimeo.com",
            "dailymotion.com", "primevideo.com", "disneyplus.com", "osnplus.com", "watchit.com", "blutv.com", "exxen.com", "kick.com"],
        ["gambling"] = ["bet365.com", "1xbet.com", "williamhill.com", "pokerstars.com", "888casino.com", "betway.com", "stake.com",
            "bwin.com", "unibet.com", "draftkings.com", "fanduel.com", "melbet.com", "parimatch.com", "betfair.com", "casino.com"],
        ["adult"] = ["pornhub.com", "xvideos.com", "xnxx.com", "xhamster.com", "redtube.com", "youporn.com", "onlyfans.com",
            "chaturbate.com", "stripchat.com", "spankbang.com", "eporner.com", "tube8.com", "brazzers.com", "livejasmin.com", "cam4.com"],
    };

    /// <summary>True when <paramref name="name"/> equals or is a sub-domain of an entry.</summary>
    public static bool Matches(string name, ICollection<string> set)
    {
        var n = name.TrimEnd('.').ToLowerInvariant();
        while (true)
        {
            if (set.Contains(n)) return true;
            var dot = n.IndexOf('.');
            if (dot < 0) return false;
            n = n[(dot + 1)..];
        }
    }

    public static WebPlan Plan(Policy p)
    {
        var w = p.Web;
        if (!w.Enabled || p.Paused) return WebPlan.Off;
        var allowed = new HashSet<string>(w.AllowedDomains.Select(d => d.ToLowerInvariant()), StringComparer.Ordinal);
        var blocked = new SortedSet<string>(StringComparer.Ordinal);
        foreach (var d in w.BlockedDomains) blocked.Add(d.ToLowerInvariant());
        foreach (var c in w.BlockedCategories) if (Categories.TryGetValue(c, out var list)) blocked.UnionWith(list);
        blocked.RemoveWhere(d => Matches(d, allowed));
        var domains = blocked.Take(MaxDomains).ToList();

        var lines = new List<string>();
        foreach (var d in domains)
        {
            lines.Add("0.0.0.0 " + d);
            if (!d.StartsWith("www.", StringComparison.Ordinal)) lines.Add("0.0.0.0 www." + d);
        }
        if (w.SafeDns)
        {
            var mapped = new HashSet<string>(lines.Select(l => l[8..]), StringComparer.Ordinal);
            foreach (var h in Google.Concat(YouTube))
                if (!mapped.Contains(h) && !Matches(h, blocked) && !Matches(h, allowed)) lines.Add(SafeSearchIp + " " + h);
        }
        return new WebPlan(true, lines, domains, [.. allowed.Order(StringComparer.Ordinal)], w.SafeDns, w.SafeDns);
    }

    /// <summary>The hosts file with our section replaced by <paramref name="lines"/> (removed when empty); the rest is kept.</summary>
    public static string MergeHosts(string existing, IReadOnlyCollection<string> lines)
    {
        var kept = new List<string>();
        var inside = false;
        foreach (var raw in existing.Replace("\r\n", "\n").Split('\n'))
        {
            if (raw.StartsWith("# AMAN FAMILY BEGIN", StringComparison.Ordinal)) { inside = true; continue; }
            if (inside) { if (raw.StartsWith(End, StringComparison.Ordinal)) inside = false; continue; }
            kept.Add(raw);
        }
        while (kept.Count > 0 && kept[^1].Length == 0) kept.RemoveAt(kept.Count - 1);
        if (lines.Count > 0)
        {
            kept.Add("");
            kept.Add(Begin);
            kept.AddRange(lines);
            kept.Add(End);
        }
        return string.Join("\r\n", kept) + "\r\n";
    }
}
