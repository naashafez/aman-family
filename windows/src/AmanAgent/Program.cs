using System.ServiceProcess;

namespace AmanAgent;

/// <summary>
/// One program, three roles:
///   (no argument, run by a parent)  set-up window: pair with a code and install for all users;
///   --service                       the guard (Windows service, SYSTEM);
///   --agent                         the child's tray icon and lock screen (started at sign-in and by the guard).
/// </summary>
internal static class Program
{
    [STAThread]
    private static int Main(string[] args)
    {
        var mode = args.FirstOrDefault() ?? "";
        if (mode == "--service")
        {
            ServiceBase.Run(new GuardService());
            return 0;
        }
        if (mode == "--console")  // for diagnosis by an administrator: the guard in a console window
        {
            using var cts = new CancellationTokenSource();
            Console.CancelKeyPress += (_, e) => { e.Cancel = true; cts.Cancel(); };
            new GuardLoop().Run(cts.Token).GetAwaiter().GetResult();
            return 0;
        }
        if (mode == "--pair")  // silent set-up by an administrator: AmanAgent.exe --pair 12345678 ["Computer name"]
        {
            if (!Installer.IsAdmin()) { Console.Error.WriteLine("run as administrator"); return 2; }
            try
            {
                var api = new Aman.Core.ApiClient(Config.ApiUrl);
                var r = api.Pair(args.ElementAtOrDefault(1) ?? "", args.ElementAtOrDefault(2) ?? Environment.MachineName, "PC",
                    Environment.OSVersion.Version.Build >= 22000 ? "Windows 11" : "Windows 10", Config.Version,
                    TimeZoneInfo.TryConvertWindowsIdToIanaId(TimeZoneInfo.Local.Id, out var iana) ? iana : "UTC").GetAwaiter().GetResult()!;
                Installer.Install(new Config.Device(Config.ApiUrl.ToString(), r.Token, r.DeviceId, r.Child.Id, r.Child.Name));
                Console.WriteLine("paired to " + r.Child.Name);
                return 0;
            }
            catch (Aman.Core.ApiException e) { Console.Error.WriteLine("pairing failed: " + e.Code); return 1; }
        }
        Application.SetHighDpiMode(HighDpiMode.PerMonitorV2);
        Application.EnableVisualStyles();
        Application.SetCompatibleTextRenderingDefault(false);
        if (mode == "--agent" || (Installer.Installed() && !Installer.IsAdmin()))
        {
            if (SessionAgent.AlreadyRunning()) return 0;
            Application.Run(new SessionAgent());
            return 0;
        }
        Application.Run(new SetupForm());
        return 0;
    }
}
