using System;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Reflection;
using System.Threading;
using System.Windows.Forms;
using System.IO;

[assembly: AssemblyTitle("LanPad 无线触控板")]
[assembly: AssemblyDescription("通过 Wi-Fi 接收已配对手机的鼠标手势")]
[assembly: AssemblyVersion("1.1.0.0")]
[assembly: AssemblyFileVersion("1.1.0.0")]

namespace LanPad
{
    internal static class Program
    {
        [STAThread]
        static void Main(string[] args)
        {
            Application.EnableVisualStyles();
            Application.SetCompatibleTextRenderingDefault(false);
            bool first;
            using (var show = new EventWaitHandle(false, EventResetMode.AutoReset, @"Local\LanPad.Show.v1", out first))
            {
                if (!first) { show.Set(); return; }
                using (var form = new Receiver(args, show)) Application.Run(form);
            }
        }
    }

    internal sealed class Receiver : Form
    {
        static readonly Color bg = Color.FromArgb(13,18,26), card = Color.FromArgb(24,33,45),
            white = Color.FromArgb(244,247,251), muted = Color.FromArgb(165,180,199),
            mint = Color.FromArgb(101,230,193), ink = Color.FromArgb(12,40,35),
            border = Color.FromArgb(47,64,81), warning = Color.FromArgb(255,176,151);
        readonly PadClient client = new PadClient();
        readonly MouseOutput mouse = new MouseOutput();
        readonly NotifyIcon tray = new NotifyIcon();
        readonly System.Windows.Forms.Timer signal = new System.Windows.Forms.Timer();
        readonly TextBox ip = new TextBox();
        readonly Label badge, headline, description, digits;
        readonly Button connect, cancel, forget;
        readonly float unit;
        string state = "offline";
        bool closing;

        int Px(int v) { return (int)Math.Round(v * unit); }
        Rectangle Rect(int x,int y,int w,int h) { return new Rectangle(Px(x),Px(y),Px(w),Px(h)); }
        Font Face(string family, float size, bool bold)
        {
            return new Font(family, size * unit, bold ? FontStyle.Bold : FontStyle.Regular, GraphicsUnit.Pixel);
        }
        Label Caption(string text, int x,int y,int w,int h, int size, Color color, bool bold)
        {
            Label c = new Label { Text = text, Bounds = Rect(x,y,w,h), AutoSize = false,
                ForeColor = color, BackColor = Color.Transparent, TextAlign = ContentAlignment.MiddleLeft,
                Font = Face("Microsoft YaHei UI",size,bold), UseMnemonic = false };
            Controls.Add(c);
            return c;
        }
        static GraphicsPath Round(Rectangle r, int radius)
        {
            var p = new GraphicsPath();
            int d = radius * 2;
            p.AddArc(r.X,r.Y,d,d,180,90);
            p.AddArc(r.Right-d,r.Y,d,d,270,90);
            p.AddArc(r.Right-d,r.Bottom-d,d,d,0,90);
            p.AddArc(r.X,r.Bottom-d,d,d,90,90);
            p.CloseFigure();
            return p;
        }
        Button ActionButton(string text, int x, int y, int width, int height, bool primary)
        {
            var b = new Button { Text = text, Bounds = Rect(x,y,width,height),
                FlatStyle = FlatStyle.Flat, Cursor = Cursors.Hand, BackColor = primary ? mint : bg,
                ForeColor = primary ? ink : muted, Font = Face("Microsoft YaHei UI",primary?15:13,primary),
                UseVisualStyleBackColor = false };
            b.FlatAppearance.BorderSize = 0;
            b.FlatAppearance.MouseOverBackColor = primary ? Color.FromArgb(140,242,213) : card;
            b.FlatAppearance.MouseDownBackColor = primary ? Color.FromArgb(66,196,162) : border;
            using (var path = Round(b.ClientRectangle,Px(primary?11:7))) b.Region = new Region(path);
            Controls.Add(b);
            return b;
        }
        protected override void OnPaint(PaintEventArgs e)
        {
            base.OnPaint(e);
            Graphics g = e.Graphics;
            g.SmoothingMode = SmoothingMode.AntiAlias;
            using (GraphicsPath field = Round(Rect(30,123,364,50),Px(10)))
            using (GraphicsPath panel = Round(Rect(30,193,364,135),Px(14)))
            using (Brush fill = new SolidBrush(card))
            using (Pen line = new Pen(ip.Focused && !ip.ReadOnly ? mint : border,unit))
            {
                g.FillPath(fill, field);
                g.DrawPath(line,field);
                g.FillPath(fill,panel);
            }
        }

        public Receiver(string[] args, EventWaitHandle show)
        {
            AutoScaleMode = AutoScaleMode.None;
            using (Graphics g = CreateGraphics()) unit = g.DpiX / 96f;
            Text = "LanPad 无线触控板";
            BackColor = bg;
            DoubleBuffered = true;
            FormBorderStyle = FormBorderStyle.FixedSingle;
            MaximizeBox = false;
            StartPosition = FormStartPosition.CenterScreen;
            ClientSize = new Size(Px(424),Px(460));
            Icon = Icon.ExtractAssociatedIcon(Application.ExecutablePath);
            Controls.Add(new PictureBox { Image = Icon.ToBitmap(), Bounds = Rect(29,27,42,42),
                SizeMode = PictureBoxSizeMode.Zoom, BackColor = bg });
            var logo = Caption("LanPad",80,22,165,46,24,white,true);
            logo.Font = Face("Segoe UI",26,true);
            badge = Caption("",233,29,160,36,13,muted,true);
            badge.TextAlign = ContentAlignment.MiddleRight;
            Caption("手机 Wi-Fi 地址",30,86,204,30,14,muted,false);
            ip.AccessibleName = "手机 Wi-Fi 地址";
            ip.BorderStyle = BorderStyle.None;
            ip.BackColor = card;
            ip.ForeColor = white;
            ip.Font = Face("Segoe UI",20,true);
            ip.MaxLength = 15;
            ip.TabIndex = 0;
            ip.Text = client.HasPairing ? client.SavedAddress : DefaultAddress(args);
            ip.SetBounds(Px(46), Px(148)-ip.PreferredHeight/2, Px(332),ip.PreferredHeight);
            ip.GotFocus += (s,e)=>Invalidate();
            ip.LostFocus += (s,e)=>Invalidate();
            ip.KeyDown += (s,e)=> {
                if (e.KeyCode == Keys.Enter && !ip.ReadOnly) {
                    e.SuppressKeyPress = true;
                    Start();
                }
            };
            Controls.Add(ip);
            forget = ActionButton("取消配对",302,84,92,34,false);
            forget.TabIndex = 3;
            forget.Click += (s,e) => {
                if (MessageBox.Show(this,"要清除这台电脑的配对记录吗？\n重新配对前，也请在手机的「设置」中取消配对。",
                    "取消配对",MessageBoxButtons.OKCancel,MessageBoxIcon.Question,
                    MessageBoxDefaultButton.Button2)==DialogResult.OK) client.Forget();
            };
            headline = Caption("",48,205,330,30,16,white,true);
            description = Caption("",48,239,330,75,14,muted,false);
            digits = Caption("",48,230,330,51,30,mint,true);
            digits.Font = Face("Consolas",33,true);
            connect = ActionButton("",30,348,364,49,true);
            connect.TabIndex = 1;
            connect.Click += (s,e) => {
                if (state == "pairing") {
                    client.Confirm();
                    connect.Enabled=false;
                    connect.Text="等待手机确认…";
                } else if (Busy()) client.Disconnect();
                else Start();
            };
            cancel = ActionButton("取消本次配对",136,405,152,38,false);
            cancel.Click += (s,e) => client.Disconnect();
            cancel.TabIndex = 2;
            var foot = Caption("最小化后在托盘运行    ·    关闭窗口退出",25,404,374,43,12,muted,false);
            foot.TextAlign = ContentAlignment.MiddleCenter;
            cancel.VisibleChanged += (s,e) => { foot.Visible = state != "pairing"; };
            client.Move += mouse.Move;
            client.Scroll += mouse.Scroll;
            client.Buttons += mouse.Buttons;
            client.Status += (mode,detail) => {
                try {
                    if (!closing && IsHandleCreated)
                        BeginInvoke(new Action(() => { if (!closing) Display(mode,detail); }));
                } catch (InvalidOperationException) {}
            };
            tray.Icon = Icon;
            tray.DoubleClick += (s,e) => Restore();
            var menu = new ContextMenuStrip();
            menu.Items.Add("打开 LanPad", null, (s,e)=>Restore());
            menu.Items.Add("断开连接",null,(s,e)=>client.Disconnect());
            menu.Items.Add("退出",null,(s,e)=>Close());
            tray.ContextMenuStrip = menu;
            tray.Visible = true;
            signal.Interval = 350;
            signal.Tick += (s,e) => { if (show.WaitOne(0)) Restore(); };
            signal.Start();
            Display("offline","");
            Shown += (s,e) => {
                if (client.HasPairing || (args.Length==2 && args[0]=="--pair")) Start();
                else if (ip.TextLength==0) ip.Focus();
                else connect.Focus();
            };
        }
        static string DefaultAddress(string[] args)
        {
            if (args.Length==2 && (args[0]=="--pair" || args[0]=="--address")) return args[1];
            string path=Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
                "LanPad","phone-ip.txt");
            try {
                if (File.Exists(path) && new FileInfo(path).Length<=32) return File.ReadAllText(path).Trim();
            } catch (IOException) {} catch (UnauthorizedAccessException) {}
            return "";
        }
        bool Busy() { return state=="connecting" || state=="retry" || state=="connected" || state=="pairing"; }
        void Start() {
            if (Busy()) return;
            ip.Text=ip.Text.Trim();
            Display("connecting",ip.Text);
            client.Connect(ip.Text,!client.HasPairing);
        }
        void Display(string status, string detail)
        {
            state=status;
            bool paired=client.HasPairing;
            bool pairing=state=="pairing";
            ip.ReadOnly=Busy();
            ip.TabStop=!Busy();
            ip.BackColor=card;
            forget.Visible=paired && !Busy();
            digits.Visible=pairing;
            cancel.Visible=pairing;
            connect.Enabled=true;
            badge.ForeColor=muted;
            headline.ForeColor=white;
            description.SetBounds(Px(48),Px(pairing?277:236),Px(330),Px(pairing?42:78));
            description.TextAlign=ContentAlignment.MiddleLeft;
            switch(status)
            {
                case "pairing":
                    badge.Text="●  等待确认";
                    badge.ForeColor=mint;
                    headline.Text="核对手机上的配对码";
                    digits.Text=detail.Substring(0,4)+" "+detail.Substring(4);
                    description.Text="仅在数字相同时，才在两端确认配对。";
                    connect.Text="数字一致，确认配对";
                    if (!Visible || WindowState==FormWindowState.Minimized) Restore();
                    break;
                case "connected":
                    badge.Text="●  已连接";
                    badge.ForeColor=mint;
                    headline.Text="无线触控板已就绪";
                    description.Text="单指移动，轻点单击，长按拖动。\n双指滑动滚动，双指轻点相当于右键。\n请保持手机上的 LanPad 在前台。";
                    connect.Text="断开连接";
                    break;
                case "connecting": case "retry":
                    badge.Text=status=="retry"?"●  正在重试":"●  正在连接";
                    headline.Text=paired?"正在连接已配对的手机":"正在请求配对";
                    description.Text=(status=="retry"?detail+"。":"请在手机上打开 LanPad。")+
                        "\n若手机地址有变化，请停止连接后更新。";
                    connect.Text="停止连接";
                    break;
                default:
                    badge.Text="●  未连接";
                    if (status=="error") {
                        headline.Text="连接未完成";
                        headline.ForeColor=warning;
                        description.Text=detail+"。\n请检查手机端的配对状态。";
                    } else {
                        headline.Text=paired?"已保存配对":"首次使用";
                        description.Text=paired?"请在手机上打开 LanPad。\n如果手机地址有变化，请在上方更新。":
                            "让手机和电脑接入同一局域网。\n打开手机上的 LanPad，输入手机显示的地址，\n然后在两端核对配对码。";
                    }
                    connect.Text=paired?"连接手机":"配对连接";
                    break;
            }
            tray.Text="LanPad  "+badge.Text;
            Invalidate();
        }
        void Restore()
        {
            Show();
            WindowState=FormWindowState.Normal;
            Activate();
        }
        protected override void OnResize(EventArgs e)
        {
            base.OnResize(e);
            if (WindowState==FormWindowState.Minimized) Hide();
        }
        protected override void OnFormClosed(FormClosedEventArgs e)
        {
            closing=true;
            signal.Dispose();
            client.Dispose();
            mouse.Buttons(0);
            tray.Visible=false;
            tray.Dispose();
            base.OnFormClosed(e);
        }
    }
}
