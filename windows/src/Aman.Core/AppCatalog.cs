namespace Aman.Core;

/// <summary>
/// Windows programs are named by their executable ("chrome.exe"), which the parent sees and sets rules for
/// like an Android package. Categories use the same names as the phone (game, social, video, audio, productivity, other).
/// </summary>
public static class AppCatalog
{
    private static readonly Dictionary<string, (string Label, string Category)> Known = new(StringComparer.OrdinalIgnoreCase)
    {
        // games and launchers
        ["steam.exe"] = ("Steam", "game"), ["steamwebhelper.exe"] = ("Steam", "game"),
        ["epicgameslauncher.exe"] = ("Epic Games", "game"), ["robloxplayerbeta.exe"] = ("Roblox", "game"),
        ["robloxstudiobeta.exe"] = ("Roblox Studio", "game"), ["minecraft.exe"] = ("Minecraft", "game"),
        ["minecraftlauncher.exe"] = ("Minecraft", "game"), ["javaw.exe"] = ("Minecraft (Java)", "game"),
        ["fortniteclient-win64-shipping.exe"] = ("Fortnite", "game"), ["valorant.exe"] = ("Valorant", "game"),
        ["riotclientservices.exe"] = ("Riot Client", "game"), ["leagueclient.exe"] = ("League of Legends", "game"),
        ["gta5.exe"] = ("GTA V", "game"), ["cs2.exe"] = ("Counter-Strike 2", "game"), ["dota2.exe"] = ("Dota 2", "game"),
        ["battle.net.exe"] = ("Battle.net", "game"), ["eadesktop.exe"] = ("EA app", "game"), ["xboxapp.exe"] = ("Xbox", "game"),
        ["gamebar.exe"] = ("Xbox Game Bar", "game"), ["pubg.exe"] = ("PUBG", "game"), ["tslgame.exe"] = ("PUBG", "game"),
        ["rocketleague.exe"] = ("Rocket League", "game"), ["genshinimpact.exe"] = ("Genshin Impact", "game"),
        // social and chat
        ["discord.exe"] = ("Discord", "social"), ["telegram.exe"] = ("Telegram", "social"), ["whatsapp.exe"] = ("WhatsApp", "social"),
        ["whatsapp.root.exe"] = ("WhatsApp", "social"), ["instagram.exe"] = ("Instagram", "social"), ["messenger.exe"] = ("Messenger", "social"),
        ["snapchat.exe"] = ("Snapchat", "social"), ["tiktok.exe"] = ("TikTok", "video"), ["skype.exe"] = ("Skype", "social"),
        // video and streaming
        ["netflix.exe"] = ("Netflix", "video"), ["vlc.exe"] = ("VLC", "video"), ["obs64.exe"] = ("OBS Studio", "video"),
        ["spotify.exe"] = ("Spotify", "audio"),
        // browsers: a parent may want to limit them; never essential
        ["chrome.exe"] = ("Google Chrome", "other"), ["msedge.exe"] = ("Microsoft Edge", "other"),
        ["firefox.exe"] = ("Firefox", "other"), ["opera.exe"] = ("Opera", "other"), ["brave.exe"] = ("Brave", "other"),
        // school and work
        ["winword.exe"] = ("Word", "productivity"), ["excel.exe"] = ("Excel", "productivity"), ["powerpnt.exe"] = ("PowerPoint", "productivity"),
        ["onenote.exe"] = ("OneNote", "productivity"), ["teams.exe"] = ("Teams", "productivity"), ["ms-teams.exe"] = ("Teams", "productivity"),
        ["zoom.exe"] = ("Zoom", "productivity"), ["notepad.exe"] = ("Notepad", "productivity"), ["code.exe"] = ("Visual Studio Code", "productivity"),
        ["acrord32.exe"] = ("Adobe Reader", "productivity"), ["mspaint.exe"] = ("Paint", "productivity"),
    };

    /// <summary>Never closed: Windows itself, the lock screen, and AMAN.</summary>
    private static readonly HashSet<string> Essential = new(StringComparer.OrdinalIgnoreCase)
    {
        "explorer.exe", "amanagent.exe", "lockapp.exe", "logonui.exe", "searchhost.exe", "searchapp.exe",
        "startmenuexperiencehost.exe", "shellexperiencehost.exe", "textinputhost.exe", "applicationframehost.exe",
        "systemsettings.exe", "taskmgr.exe", "dwm.exe", "csrss.exe", "winlogon.exe", "ctfmon.exe", "sihost.exe",
        "consent.exe", "credentialuihost.exe", "openwith.exe", "rundll32.exe", "smartscreen.exe",
    };

    public static string Normalize(string exe) => exe[(exe.LastIndexOfAny(['\\', '/']) + 1)..].ToLowerInvariant();

    public static bool IsEssential(string exe) => Essential.Contains(Normalize(exe));

    public static string Category(string exe) => Known.TryGetValue(Normalize(exe), out var k) ? k.Category : "other";

    public static string Label(string exe, string? fallback = null)
    {
        if (Known.TryGetValue(Normalize(exe), out var k)) return k.Label;
        var name = string.IsNullOrWhiteSpace(fallback) ? Path.GetFileNameWithoutExtension(exe) : fallback;
        return name.Length > 120 ? name[..120] : name;
    }

    /// <summary>A program name the server accepts as a "package" (letters first, then a dot part: "chrome.exe").</summary>
    public static string? PackageName(string exe)
    {
        var n = Normalize(exe);
        if (!n.EndsWith(".exe")) return null;
        var stem = new string(n[..^4].Select(c => char.IsAsciiLetterOrDigit(c) || c == '_' ? c : '_').ToArray());
        if (stem.Length == 0 || !char.IsAsciiLetter(stem[0])) stem = "app_" + stem;
        return stem + ".exe";
    }
}
