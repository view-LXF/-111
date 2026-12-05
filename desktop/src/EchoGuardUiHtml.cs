using System;
using System.IO;
using System.Reflection;
using System.Text;
namespace EchoGuardDesktop {
    public static class EchoGuardUiHtml {
        public static string HtmlContent { get {
            var assembly=Assembly.GetExecutingAssembly();
            foreach(string name in assembly.GetManifestResourceNames())
                if(name.EndsWith("desktop.html",StringComparison.OrdinalIgnoreCase))
                    using(var reader=new StreamReader(assembly.GetManifestResourceStream(name),Encoding.UTF8))return reader.ReadToEnd();
            throw new FileNotFoundException("安装包缺少界面资源");
        } }
    }
}