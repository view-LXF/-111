using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Drawing;
using System.Drawing.Imaging;
using System.IO;
using System.Reflection;
using System.Text;
using System.Threading;
using System.Web.Script.Serialization;

namespace EchoGuardDesktop
{
    public static class WindowsTicketOcr
    {
        public sealed class Result { public string Text, Language; }

        private static readonly object DaemonLock = new object();
        private static Process _daemon;
        private static bool _daemonReady;
        private static bool _exitHooked;

        private static string LoadOcrScript()
        {
            Assembly assembly = Assembly.GetExecutingAssembly();
            foreach (string name in assembly.GetManifestResourceNames())
                if (name.EndsWith("WindowsOcr.ps1", StringComparison.OrdinalIgnoreCase))
                    using (var reader = new StreamReader(assembly.GetManifestResourceStream(name), Encoding.UTF8))
                        return reader.ReadToEnd();
            throw new InvalidOperationException("安装包缺少识票组件，请重新构建");
        }

        private static string WriteTempScript()
        {
            string dir = Path.Combine(Path.GetTempPath(), "EchoGuardOcrRuntime");
            Directory.CreateDirectory(dir);
            string path = Path.Combine(dir, "WindowsOcr_daemon.ps1");
            File.WriteAllText(path, LoadOcrScript(), new UTF8Encoding(true));
            return path;
        }

        private static void EnsureDaemonLocked()
        {
            if (!_exitHooked)
            {
                _exitHooked = true;
                AppDomain.CurrentDomain.ProcessExit += delegate { Shutdown(); };
            }
            if (_daemon != null && !_daemon.HasExited && _daemonReady) return;
            DisposeDaemonLocked();

            string scriptPath = WriteTempScript();
            var info = new ProcessStartInfo
            {
                FileName = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.System), "WindowsPowerShell", "v1.0", "powershell.exe"),
                Arguments = "-NoProfile -NonInteractive -ExecutionPolicy Bypass -File \"" + scriptPath + "\" --daemon",
                UseShellExecute = false, CreateNoWindow = true, WindowStyle = ProcessWindowStyle.Hidden,
                RedirectStandardInput = true, RedirectStandardOutput = true, RedirectStandardError = true,
                StandardOutputEncoding = Encoding.UTF8, StandardErrorEncoding = Encoding.UTF8
            };
            _daemon = Process.Start(info);
            var readyTask = _daemon.StandardOutput.ReadLineAsync();
            if (!readyTask.Wait(15000))
            {
                DisposeDaemonLocked();
                throw new TimeoutException("Windows 识票预热超时");
            }
            string readyLine = readyTask.GetAwaiter().GetResult();
            if (readyLine != "READY")
            {
                string err = _daemon.StandardError.ReadToEnd();
                DisposeDaemonLocked();
                throw new InvalidOperationException("Windows 识票组件未能启动：" + readyLine + " " + err);
            }
            _daemonReady = true;
        }

        private static void DisposeDaemonLocked()
        {
            _daemonReady = false;
            var proc = _daemon;
            _daemon = null;
            if (proc == null) return;
            try
            {
                if (!proc.HasExited)
                {
                    try { proc.StandardInput.WriteLine("__EXIT__"); proc.StandardInput.Flush(); proc.StandardInput.Close(); } catch { }
                    if (!proc.WaitForExit(350))
                    {
                        try { proc.Kill(); } catch { }
                        proc.WaitForExit(300);
                    }
                }
            }
            catch { }
            finally { try { proc.Dispose(); } catch { } }
        }

        public static void WarmupAsync()
        {
            ThreadPool.QueueUserWorkItem(delegate
            {
                lock (DaemonLock)
                {
                    try { EnsureDaemonLocked(); } catch { DisposeDaemonLocked(); }
                }
            });
        }

        public static void Shutdown()
        {
            lock (DaemonLock) { DisposeDaemonLocked(); }
        }

        public static Result Recognize(string imagePath)
        {
            if (!File.Exists(imagePath)) throw new FileNotFoundException("找不到票据图片", imagePath);
            string b64 = Convert.ToBase64String(Encoding.UTF8.GetBytes(imagePath));
            lock (DaemonLock)
            {
                for (int attempt = 0; attempt < 2; attempt++)
                {
                    EnsureDaemonLocked();
                    try
                    {
                        _daemon.StandardInput.WriteLine(b64);
                        _daemon.StandardInput.Flush();
                        var lineTask = _daemon.StandardOutput.ReadLineAsync();
                        if (!lineTask.Wait(30000))
                        {
                            DisposeDaemonLocked();
                            throw new TimeoutException("识票超时，请换一张更清晰的图片");
                        }
                        string text = lineTask.GetAwaiter().GetResult();
                        if (string.IsNullOrEmpty(text))
                        {
                            DisposeDaemonLocked();
                            if (attempt == 0) continue;
                            throw new InvalidOperationException("Windows 识票管道意外中断");
                        }
                        var result = new JavaScriptSerializer().Deserialize<Dictionary<string, object>>(text);
                        if (result == null || !result.ContainsKey("ok") || !Convert.ToBoolean(result["ok"]))
                            throw new InvalidOperationException(result != null && result.ContainsKey("error") ? Convert.ToString(result["error"]) : "无法识别该图片");
                        return new Result { Text = Convert.ToString(result["text"]), Language = Convert.ToString(result["language"]) };
                    }
                    catch (IOException)
                    {
                        DisposeDaemonLocked();
                        if (attempt == 1) throw;
                    }
                }
            }
            throw new InvalidOperationException("识票管道未能返回结果");
        }
        public static void CreateSample(string path,string type)
        {
            Directory.CreateDirectory(Path.GetDirectoryName(path));
            using(var bitmap=new Bitmap(1000,640))
            using(var graphics=Graphics.FromImage(bitmap))
            using(var title=new Font("Microsoft YaHei",30,FontStyle.Bold))
            using(var number=new Font("Microsoft YaHei",56,FontStyle.Bold))
            using(var body=new Font("Microsoft YaHei",22))
            {
                graphics.Clear(Color.White);
                graphics.DrawString(type=="TRAIN"?"中国铁路电子客票":type=="HOSP"?"医院门诊候诊单":"取餐凭证",title,Brushes.Black,50,40);
                graphics.DrawString(type=="TRAIN"?"检票口: 12B":type=="HOSP"?"排队号: B106":"取茶号: A38",number,Brushes.Black,50,175);
                graphics.DrawString(type=="TRAIN"?"G102次  到达站: 南京南站":"请在等候区留意叫号",body,Brushes.Black,50,350);
                graphics.DrawString("示例图像  由本机 OCR 实际识别",body,Brushes.DimGray,50,475);
                bitmap.Save(path,ImageFormat.Png);
            }
        }
    }
}
