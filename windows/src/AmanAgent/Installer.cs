using System.Diagnostics;
using System.Security.Principal;
using Microsoft.Win32;

namespace AmanAgent;

/// <summary>Installs AMAN on the computer for every user (needs an administrator once) and removes it.</summary>
public static class Installer
{
    public static bool IsAdmin() => new WindowsPrincipal(WindowsIdentity.GetCurrent()).IsInRole(WindowsBuiltInRole.Administrator);

    public static bool Installed() => File.Exists(Config.InstalledExe) && ServiceExists();

    private static bool ServiceExists() => Run("sc.exe", $"query {Config.ServiceName}") == 0;

    private static int Run(string exe, string args)
    {
        using var p = Process.Start(new ProcessStartInfo(exe, args) { CreateNoWindow = true, UseShellExecute = false, RedirectStandardOutput = true })!;
        p.StandardOutput.ReadToEnd();
        p.WaitForExit();
        return p.ExitCode;
    }

    /// <summary>Copies the program, registers the guard service (restarted if it stops) and starts the tray app at sign-in.</summary>
    public static void Install(Config.Device device)
    {
        Config.SaveDevice(device);
        Directory.CreateDirectory(Config.InstallDir);
        var self = Environment.ProcessPath!;
        if (ServiceExists()) { Run("sc.exe", $"stop {Config.ServiceName}"); Thread.Sleep(1500); }
        foreach (var p in Process.GetProcessesByName("AmanAgent").Where(p => p.Id != Environment.ProcessId))
            try { p.Kill(); p.WaitForExit(3000); } catch (Exception) { /* already gone */ }
        if (!string.Equals(Path.GetFullPath(self), Path.GetFullPath(Config.InstalledExe), StringComparison.OrdinalIgnoreCase))
            File.Copy(self, Config.InstalledExe, overwrite: true);
        if (!ServiceExists())
            Run("sc.exe", $"create {Config.ServiceName} binPath= \"\\\"{Config.InstalledExe}\\\" --service\" start= auto DisplayName= \"AMAN Family protection\"");
        Run("sc.exe", $"description {Config.ServiceName} \"Applies the family's screen-time rules on this computer.\"");
        Run("sc.exe", $"failure {Config.ServiceName} reset= 60 actions= restart/2000/restart/2000/restart/5000");
        Run("sc.exe", $"sdset {Config.ServiceName} D:(A;;CCLCSWRPWPDTLOCRRC;;;SY)(A;;CCDCLCSWRPWPDTLOCRSDRCWDWO;;;BA)(A;;CCLCSWLOCRRC;;;IU)(A;;CCLCSWLOCRRC;;;SU)");
        using (var run = Registry.LocalMachine.CreateSubKey(@"SOFTWARE\Microsoft\Windows\CurrentVersion\Run"))
            run.SetValue(Config.RunValue, $"\"{Config.InstalledExe}\" --agent");
        Run("sc.exe", $"start {Config.ServiceName}");
    }

    /// <summary>Removal is allowed only after the parent PIN was checked by the service.</summary>
    public static void UninstallFromService()
    {
        try
        {
            Thread.Sleep(1500);  // let the "ok" reach the parent's screen first
            using (var run = Registry.LocalMachine.OpenSubKey(@"SOFTWARE\Microsoft\Windows\CurrentVersion\Run", writable: true))
                run?.DeleteValue(Config.RunValue, throwOnMissingValue: false);
            var device = Config.LoadDevice();
            if (device != null)
                try { new Aman.Core.ApiClient(new Uri(device.Api), device.Token).Unlink().Wait(10_000); } catch (Exception) { /* offline: a parent can unlink it from the app */ }
            WebGuard.Clear();  // hosts section, browser policies and DNS back as they were
            foreach (var p in Process.GetProcessesByName("AmanAgent").Where(p => p.Id != Environment.ProcessId))
                try { p.Kill(); } catch (Exception) { /* gone */ }
            try { Directory.Delete(Config.DataDir, recursive: true); } catch (IOException) { /* a file in use: harmless leftovers */ }
            // no restart after this exit, then the service is deleted as soon as this process ends
            Run("sc.exe", $"failure {Config.ServiceName} reset= 0 actions= \"\"");
            Run("sc.exe", $"delete {Config.ServiceName}");
            Process.Start(new ProcessStartInfo("cmd.exe", $"/c ping -n 6 127.0.0.1 > nul & rmdir /s /q \"{Config.InstallDir}\"")
                { CreateNoWindow = true, UseShellExecute = false });
            Environment.Exit(0);
        }
        catch (Exception e) { Config.Log("uninstall: " + e.Message); }
    }
}
