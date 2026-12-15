using System.Reflection;
using System.Security.AccessControl;
using System.Security.Principal;
using System.Text.Json;
using Aman.Core;

namespace AmanAgent;

/// <summary>Where things live. The data folder is readable and writable only by Windows and administrators.</summary>
public static class Config
{
    public const string ServiceName = "AmanFamilyGuard";
    public const string PipeName = "AmanFamilyGuard";
    public const string RunValue = "AmanFamily";

    public static string InstallDir => Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles), "AmanFamily");
    public static string InstalledExe => Path.Combine(InstallDir, "AmanAgent.exe");
    public static string DataDir => Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.CommonApplicationData), "AmanFamily");
    public static string DeviceFile => Path.Combine(DataDir, "device.json");
    public static string LedgerFile => Path.Combine(DataDir, "usage.json");
    public static string StateFile => Path.Combine(DataDir, "state.json");
    public static string LogFile => Path.Combine(DataDir, "guard.log");

    public static Uri ApiUrl =>
        new(Environment.GetEnvironmentVariable("AMAN_API_URL")
            ?? typeof(Config).Assembly.GetCustomAttributes<AssemblyMetadataAttribute>().FirstOrDefault(a => a.Key == "AmanApiUrl")?.Value
            ?? "https://201-58-231-43.sslip.io/");

    public static string Version => typeof(Config).Assembly.GetName().Version?.ToString(3) ?? "2.0.0";

    public sealed record Device(string Api, string Token, string DeviceId, string ChildId, string ChildName);

    public static Device? LoadDevice()
    {
        try { return File.Exists(DeviceFile) ? JsonSerializer.Deserialize<Device>(File.ReadAllText(DeviceFile)) : null; }
        catch (Exception e) when (e is IOException or JsonException or UnauthorizedAccessException) { return null; }
    }

    public static void SaveDevice(Device d)
    {
        EnsureDataDir();
        File.WriteAllText(DeviceFile, JsonSerializer.Serialize(d));
    }

    public static DeviceState? LoadState()
    {
        try { return File.Exists(StateFile) ? JsonSerializer.Deserialize<DeviceState>(File.ReadAllText(StateFile), Json.Options) : null; }
        catch (Exception e) when (e is IOException or JsonException or UnauthorizedAccessException) { return null; }
    }

    public static void SaveState(DeviceState s) => File.WriteAllText(StateFile, JsonSerializer.Serialize(s, Json.Options));

    /// <summary>SYSTEM and Administrators only: the child cannot read the device token or edit the time used.</summary>
    public static void EnsureDataDir()
    {
        var dir = Directory.CreateDirectory(DataDir);
        var sec = new DirectorySecurity();
        sec.SetAccessRuleProtection(isProtected: true, preserveInheritance: false);
        var inherit = InheritanceFlags.ContainerInherit | InheritanceFlags.ObjectInherit;
        foreach (var sid in new[] { WellKnownSidType.LocalSystemSid, WellKnownSidType.BuiltinAdministratorsSid })
            sec.AddAccessRule(new FileSystemAccessRule(new SecurityIdentifier(sid, null), FileSystemRights.FullControl, inherit, PropagationFlags.None, AccessControlType.Allow));
        dir.SetAccessControl(sec);
    }

    public static void Log(string line)
    {
        try
        {
            if (File.Exists(LogFile) && new FileInfo(LogFile).Length > 1_000_000) File.Move(LogFile, LogFile + ".old", true);
            File.AppendAllText(LogFile, $"{DateTime.Now:yyyy-MM-dd HH:mm:ss} {line}{Environment.NewLine}");
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException) { }
    }
}
