using System.Text.Json;
using Aman.Core;
using Xunit;

public class CoreTests
{
    private static readonly DateTime Wed = new(2026, 12, 16, 16, 0, 0);  // a Wednesday afternoon
    private static long Ms(DateTime d) => new DateTimeOffset(d).ToUnixTimeMilliseconds();

    private static GuardCore Guard(Policy p, int otherMinutes = 0, List<Grant>? grants = null)
    {
        var g = new GuardCore(new UsageLedger(null, Wed));
        g.SetState(new DeviceState { Policy = p, Day = "2026-12-16", OtherMinutes = otherMinutes, Grants = grants ?? [] });
        return g;
    }

    private static void Use(GuardCore g, string exe, int minutes)
    {
        for (var i = 0; i < minutes * 6; i++) g.Tick(Wed, exe, true, 10);
    }

    [Fact]
    public void NoRulesMeansNothingIsBlocked()
    {
        var g = Guard(new Policy());
        Use(g, "Roblox.exe", 300);
        var v = g.Evaluate(Wed, Ms(Wed), [new RunningApp("RobloxPlayerBeta.exe", 1)]);
        Assert.False(v.CoverScreen);
        Assert.Empty(v.CloseApps);
        Assert.Null(v.RemainingMinutes);
    }

    [Fact]
    public void DailyTimeIsSharedWithThePhoneWhenTheParentSaysSo()
    {
        var shared = Guard(new Policy { DailyLimitMinutes = 120 }, otherMinutes: 100);
        Use(shared, "chrome.exe", 25);
        var v = shared.Evaluate(Wed, Ms(Wed), []);
        Assert.True(v.CoverScreen);
        Assert.Equal(BlockReason.DailyLimit, v.ScreenReason);

        var separate = Guard(new Policy { DailyLimitMinutes = 120, SharedLimit = false }, otherMinutes: 100);
        Use(separate, "chrome.exe", 25);
        Assert.Equal(95, separate.Evaluate(Wed, Ms(Wed), []).RemainingMinutes);
    }

    [Fact]
    public void IdleTimeAndWindowsItselfDoNotCountForApps()
    {
        var g = Guard(new Policy());
        g.Tick(Wed, "chrome.exe", false, 10);
        g.Tick(Wed, "explorer.exe", true, 60);
        g.Tick(Wed, "chrome.exe", true, 600);  // a jump (sleep) is not use
        Assert.Equal(1, g.Ledger.TotalMinutes(Wed));
        Assert.Empty(g.Ledger.AppMinutes(Wed).Where(kv => kv.Value > 0));
    }

    [Fact]
    public void BlockedAppsAndCategoriesAreClosedButWindowsIsNot()
    {
        var p = new Policy { BlockedCategories = ["game"], AppRules = [new AppRule { Package = "discord.exe", Mode = "block" }] };
        var v = Guard(p).Evaluate(Wed, Ms(Wed), [new("Steam.exe", 1), new("discord.exe", 2), new("WINWORD.EXE", 3), new("explorer.exe", 4)]);
        Assert.False(v.CoverScreen);
        Assert.Equal(["Steam.exe", "discord.exe"], v.CloseApps);
    }

    [Fact]
    public void AppLimitClosesOnlyThatApp()
    {
        var g = Guard(new Policy { AppRules = [new AppRule { Package = "chrome.exe", Mode = "limit", LimitMinutes = 30 }] });
        Use(g, "chrome.exe", 31);
        var v = g.Evaluate(Wed, Ms(Wed), [new("chrome.exe", 1), new("code.exe", 2)]);
        Assert.Equal(["chrome.exe"], v.CloseApps);
        // a parent's extra time for that app opens it again
        g.SetState(g.State! with { Grants = [new Grant { Minutes = 15, Package = "chrome.exe" }] });
        Assert.Empty(g.Evaluate(Wed, Ms(Wed), [new("chrome.exe", 1)]).CloseApps);
    }

    [Fact]
    public void ALockCoversTheScreenUntilItEndsOrThePinIsUsed()
    {
        var until = new DateTimeOffset(Wed.AddMinutes(30)).ToUnixTimeSeconds();
        var g = Guard(new Policy { LockUntil = until, LockFull = true });
        var v = g.Evaluate(Wed, Ms(Wed), []);
        Assert.True(v.CoverScreen);
        Assert.Equal(until, v.LockUntil);
        Assert.False(g.Evaluate(Wed.AddMinutes(31), Ms(Wed.AddMinutes(31)), []).CoverScreen);
        g.PinUnlockedUntilMs = Ms(Wed) + 60_000;
        Assert.False(g.Evaluate(Wed, Ms(Wed), []).CoverScreen);
    }

    [Fact]
    public void BedtimeOverMidnightCoversTheScreenAndStudyTimeAllowsSchoolApps()
    {
        var bed = new Schedule { Id = "b", Kind = "bedtime", Start = "21:30", End = "07:00" };
        var g = Guard(new Policy { Schedules = [bed] });
        var night = new DateTime(2026, 12, 17, 2, 0, 0);
        Assert.Equal(BlockReason.Schedule, g.Evaluate(night, Ms(night), []).ScreenReason);
        Assert.False(g.Evaluate(Wed, Ms(Wed), []).CoverScreen);

        var study = new Schedule { Id = "s", Kind = "study", Start = "15:00", End = "18:00", AllowedPackages = ["winword.exe"] };
        var v = Guard(new Policy { Schedules = [study] }).Evaluate(Wed, Ms(Wed), [new("WINWORD.EXE", 1), new("chrome.exe", 2)]);
        Assert.False(v.CoverScreen);
        Assert.Equal(["chrome.exe"], v.CloseApps);
    }

    [Fact]
    public void ParentPinIsCheckedOffline()
    {
        // made by the server's hash_pin (pbkdf2_sha256, 200000 iterations)
        var salt = Convert.FromHexString("00112233445566778899aabbccddeeff");
        var hash = System.Security.Cryptography.Rfc2898DeriveBytes.Pbkdf2("4321", salt, 200_000, System.Security.Cryptography.HashAlgorithmName.SHA256, 32);
        var stored = $"pbkdf2_sha256$200000${Convert.ToHexString(salt).ToLowerInvariant()}${Convert.ToHexString(hash).ToLowerInvariant()}";
        Assert.True(Pin.Verify(stored, "4321"));
        Assert.False(Pin.Verify(stored, "1234"));
        Assert.False(Pin.Verify("garbage", "4321"));
    }

    [Fact]
    public void ProgramNamesBecomeValidPackageNames()
    {
        Assert.Equal("chrome.exe", AppCatalog.PackageName(@"C:\Program Files\Google\Chrome\chrome.exe"));
        Assert.Equal("app_7zfm.exe", AppCatalog.PackageName("7zFM.exe"));
        Assert.Equal("fortniteclient_win64_shipping.exe", AppCatalog.PackageName("FortniteClient-Win64-Shipping.exe"));
        Assert.Null(AppCatalog.PackageName("readme.txt"));
    }

    [Fact]
    public void TheLedgerSurvivesARestartButNotMidnight()
    {
        var path = Path.Combine(Path.GetTempPath(), "aman-ledger-" + Guid.NewGuid() + ".json");
        var l = new UsageLedger(path, Wed);
        for (var i = 0; i < 60; i++) l.Add(Wed, "chrome.exe", 10);
        l.Save();
        Assert.Equal(10, new UsageLedger(path, Wed).TotalMinutes(Wed));
        Assert.Equal(0, new UsageLedger(path, Wed.AddDays(1)).TotalMinutes(Wed.AddDays(1)));
        File.Delete(path);
    }

    [Fact]
    public void ServerStateIsRead()
    {
        const string json = """
        {"child":{"id":"c1","name":"Yahya","avatar":"star","points":0},"other_minutes":40,"zones_version":0,
         "policy_version":3,"policy":{"daily_limit_minutes":90,"weekend_days":[5,6],"blocked_categories":["game"],
         "app_rules":[{"package":"chrome.exe","mode":"limit","limit_minutes":30}],"always_allowed":[],"schedules":[],
         "web":{"enabled":true},"lock_until":null,"lock_full":false,"paused":false,"shared_limit":true,
         "location":{"enabled":true,"interval_minutes":15},"uninstall_protection":true},
         "pin_hash":null,"day":"2026-12-16","grants":[{"minutes":15,"package":null,"source":"bonus"}],"tasks":[],"requests":[],"server_time":1}
        """;
        var s = JsonSerializer.Deserialize<DeviceState>(json, Json.Options)!;
        Assert.Equal("Yahya", s.Child.Name);
        Assert.Equal(90, s.Policy.DailyLimitMinutes);
        Assert.Equal(30, s.Policy.AppRules[0].LimitMinutes);
        Assert.Equal(40, s.OtherMinutes);
        Assert.Equal(15, s.Grants[0].Minutes);
    }
}

public class WebFilterTests
{
    [Fact]
    public void PlanBlocksDomainsAndCategoriesAndForcesSafeSearch()
    {
        var p = new Policy { Web = new WebPolicy { BlockedDomains = ["badsite.example"], BlockedCategories = ["gambling"],
            AllowedDomains = ["stake.com"] } };
        var plan = WebFilter.Plan(p);
        Assert.True(plan.Active);
        Assert.Contains("0.0.0.0 badsite.example", plan.HostsLines);
        Assert.Contains("0.0.0.0 www.badsite.example", plan.HostsLines);
        Assert.Contains("0.0.0.0 bet365.com", plan.HostsLines);
        Assert.DoesNotContain("0.0.0.0 stake.com", plan.HostsLines);  // allowed wins
        Assert.Contains(WebFilter.SafeSearchIp + " www.google.com", plan.HostsLines);
        Assert.Contains(WebFilter.SafeSearchIp + " www.youtube.com", plan.HostsLines);
        Assert.True(plan.FamilyDns);
        Assert.Contains("badsite.example", plan.Blocklist);
    }

    [Fact]
    public void BlockedVideoWinsOverRestrictedYouTube()
    {
        var plan = WebFilter.Plan(new Policy { Web = new WebPolicy { BlockedCategories = ["video"] } });
        Assert.Contains("0.0.0.0 youtube.com", plan.HostsLines);
        Assert.DoesNotContain(WebFilter.SafeSearchIp + " www.youtube.com", plan.HostsLines);
    }

    [Fact]
    public void OffWhenDisabledOrPaused()
    {
        Assert.False(WebFilter.Plan(new Policy { Web = new WebPolicy { Enabled = false } }).Active);
        Assert.False(WebFilter.Plan(new Policy { Paused = true }).Active);
        var noSafe = WebFilter.Plan(new Policy { Web = new WebPolicy { SafeDns = false, BlockedCategories = [] } });
        Assert.True(noSafe.Active);
        Assert.Empty(noSafe.HostsLines);
        Assert.False(noSafe.FamilyDns);
    }

    [Fact]
    public void HostsSectionIsReplacedAndRemovedCleanly()
    {
        var original = "# Copyright\r\n127.0.0.1 localhost\r\n";
        var on = WebFilter.MergeHosts(original, ["0.0.0.0 a.example"]);
        Assert.Contains(WebFilter.Begin, on);
        Assert.Contains("127.0.0.1 localhost", on);
        var again = WebFilter.MergeHosts(on, ["0.0.0.0 b.example"]);
        Assert.DoesNotContain("a.example", again);
        Assert.Equal(2, again.Split(WebFilter.End).Length);  // exactly one section
        var off = WebFilter.MergeHosts(again, []);
        Assert.Equal(original, off);
    }

    [Fact]
    public void WebRulesComeFromTheServerJson()
    {
        var s = System.Text.Json.JsonSerializer.Deserialize<DeviceState>(
            "{\"policy\":{\"web\":{\"enabled\":true,\"safe_dns\":false,\"blocked_domains\":[\"x.example\"]}}}", Json.Options)!;
        Assert.False(s.Policy.Web.SafeDns);
        Assert.Equal(["x.example"], s.Policy.Web.BlockedDomains);
    }
}
