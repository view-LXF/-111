using System;
using System.Collections.Generic;
using System.Drawing;
using System.Drawing.Imaging;
using System.Globalization;
using System.IO;
using System.IO.Compression;
using System.Reflection;
using System.Runtime.InteropServices;
using System.Text;
using System.Text.RegularExpressions;
using System.Threading;
using System.Web.Script.Serialization;
using System.Windows.Forms;
using Microsoft.Web.WebView2.Core;
using Microsoft.Web.WebView2.WinForms;

namespace EchoGuardDesktop
{
    internal static class Program
    {
        [DllImport("user32.dll")]
        private static extern bool SetProcessDPIAware();

        [DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
        private static extern IntPtr LoadLibrary(string lpFileName);

        [DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
        private static extern bool SetDllDirectory(string lpPathName);

        public static string RuntimeRootDir;

        [STAThread]
        private static void Main(string[] args)
        {
            try { SetProcessDPIAware(); } catch { }
            try { Console.OutputEncoding = new UTF8Encoding(false); } catch { }

            RuntimeRootDir = Path.Combine(
                Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
                "EchoGuard",
                "DesktopRuntime_v260"
            );
            if (args != null && args.Length >= 2 && args[0] == "--auto-ui-check")
                RuntimeRootDir = Path.Combine(Path.GetDirectoryName(Path.GetFullPath(args[1])), "desktop-ui-sandbox");
            string binDir = Path.Combine(RuntimeRootDir, "bin");
            Directory.CreateDirectory(binDir);

            // 优先释放 WebView2Loader.dll 原生库以便单文件 EXE 零依赖启动
            EnsureEmbeddedFileExtracted("WebView2Loader.dll", Path.Combine(binDir, "WebView2Loader.dll"));
            SetDllDirectory(binDir);
            LoadLibrary(Path.Combine(binDir, "WebView2Loader.dll"));
            if (File.Exists(Path.Combine(binDir, "onnxruntime.dll"))) LoadLibrary(Path.Combine(binDir, "onnxruntime.dll"));
            if (File.Exists(Path.Combine(binDir, "sherpa-onnx-c-api.dll"))) LoadLibrary(Path.Combine(binDir, "sherpa-onnx-c-api.dll"));

            AppDomain.CurrentDomain.AssemblyResolve += OnResolveEmbeddedAssembly;

            Application.EnableVisualStyles();
            Application.SetCompatibleTextRenderingDefault(false);
            LaunchMainWindow(args);
        }

        private static void LaunchMainWindow(string[] args)
        {
            string autoShotPath = null;
            if (args != null && args.Length >= 2 && (args[0] == "--auto-demo-capture" || args[0] == "--auto-ui-check"))
            {
                autoShotPath = args[1];
            }
            Application.Run(new MainForm(autoShotPath, args != null && args.Length >= 1 && args[0] == "--auto-ui-check"));
        }

        private static Assembly OnResolveEmbeddedAssembly(object sender, ResolveEventArgs args)
        {
            string shortName = new AssemblyName(args.Name).Name + ".dll";
            Assembly executing = Assembly.GetExecutingAssembly();
            foreach (string resName in executing.GetManifestResourceNames())
            {
                if (resName.EndsWith(shortName, StringComparison.OrdinalIgnoreCase))
                {
                    using (Stream s = executing.GetManifestResourceStream(resName))
                    {
                        if (s == null) return null;
                        byte[] raw = new byte[s.Length];
                        s.Read(raw, 0, raw.Length);
                        return Assembly.Load(raw);
                    }
                }
            }
            return null;
        }

        public static void EnsureEmbeddedFileExtracted(string resSuffix, string targetPath)
        {
            if (File.Exists(targetPath) && new FileInfo(targetPath).Length > 0) return;
            Assembly executing = Assembly.GetExecutingAssembly();
            foreach (string resName in executing.GetManifestResourceNames())
            {
                if (resName.EndsWith(resSuffix, StringComparison.OrdinalIgnoreCase))
                {
                    using (Stream s = executing.GetManifestResourceStream(resName))
                    {
                        if (s == null) return;
                        Directory.CreateDirectory(Path.GetDirectoryName(targetPath));
                        using (FileStream fs = new FileStream(targetPath, FileMode.Create, FileAccess.Write))
                        {
                            s.CopyTo(fs);
                        }
                    }
                    return;
                }
            }
        }
    }

}
