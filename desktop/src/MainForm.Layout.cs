using System;
using System.Drawing;
using System.Windows.Forms;

namespace EchoGuardDesktop
{
    internal sealed partial class MainForm
    {
        Size _normalMinimumSize;

        protected override void OnLoad(EventArgs e)
        {
            var area = Screen.FromControl(this).WorkingArea;
            _normalMinimumSize = new Size(
                Math.Min((int)(342 * _dpiScale), area.Width - 40),
                Math.Min((int)(460 * _dpiScale), area.Height - 40));
            MinimumSize = _normalMinimumSize;
            Size = new Size(
                Math.Min((int)(1080 * _dpiScale), area.Width - 40),
                Math.Min((int)(780 * _dpiScale), area.Height - 40));

            // 退出悬浮小窗时，先恢复窄窗下限，再由窗口切换逻辑还原原来的位置和尺寸。
            MinimumSizeChanged += delegate
            {
                if (!_mini && MinimumSize != _normalMinimumSize) MinimumSize = _normalMinimumSize;
            };

            Text = "听界";
            BackColor = _darkTheme ? Color.FromArgb(16, 19, 27) : Color.FromArgb(245, 247, 251);
            _webView.DefaultBackgroundColor = BackColor;
            base.OnLoad(e);
        }
    }
}
