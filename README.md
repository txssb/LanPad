# LanPad 无线触控板

用 Android 手机控制 Windows 鼠标。手机和电脑通过局域网直连，支持横竖屏、指针旋转、双指滚动和拖动。日常使用只需要 Wi-Fi，无需数据线、蓝牙或账号。

**[下载最新完整包](https://github.com/txssb/LanPad/releases/latest/download/LanPad-Windows-Android.zip)**　·　[查看版本记录](https://github.com/txssb/LanPad/releases)

| 设备 | 下载 | 使用环境 |
| --- | --- | --- |
| Android 手机 | [LanPad.apk](https://github.com/txssb/LanPad/releases/latest/download/LanPad.apk) | Android 9 及以上 |
| Windows 电脑 | [LanPad.exe](https://github.com/txssb/LanPad/releases/latest/download/LanPad.exe) | Windows 10 或 11，.NET Framework 4.8 |
| 同时下载两端 | [LanPad-Windows-Android.zip](https://github.com/txssb/LanPad/releases/latest/download/LanPad-Windows-Android.zip) | 含 APK、EXE 和中文使用说明 |

[SHA-256 校验值](https://github.com/txssb/LanPad/releases/latest/download/SHA256SUMS.txt) 可用于核对下载文件。Windows 端为免安装程序，未做 Authenticode 签名。

## 第一次连接

1. 手机连上 Wi-Fi，电脑通过网线或 Wi-Fi 接入同一局域网。两台设备需要能够互相访问。
2. 在手机上安装并打开「LanPad 触控板」。在电脑上双击 `LanPad.exe`，输入手机显示的 Wi-Fi 地址，点「配对连接」。
3. 核对两端显示的 8 位数字。只在自己发起请求且数字相同时，才在手机和电脑上分别确认。配对码 60 秒有效，超时可重试。
4. 两端显示「已连接」后，在手机触控区滑动。以后打开两端程序即可自动连接上次的地址。

**从 1.0 升级**　直接在手机上覆盖安装本项目发布的新版 APK，保留原配对。方向功能在手机端生效，原电脑端仍可使用。更新 EXE 时，请先退出正在运行的旧版。

## 调整方向

点手机首页右上角的「方向」，选择后点「应用」。应用会记住设置。

- **屏幕朝向**　竖屏、左横、倒置、右横、自动。「左横」表示手机顶部朝左，「右横」表示手机顶部朝右。手机横放在桌面时，选择对应的固定朝向即可。选「自动」可跟随传感器旋转。
- **指针方向**　在当前屏幕坐标的基础上，额外顺时针旋转 0°、90°、180° 或 270°。默认 0° 时手指往哪滑，指针就往哪移。选 90° 时，右滑向下，上滑向右。
- **左右与上下反转**　可独立切换，先旋转再反转。弹窗显示右滑和上滑的效果。拖动和双指滚动同步调整，左右键功能不交换。
- **恢复默认**　点「恢复默认」再点「应用」，回到竖屏、指针 0°、两轴不反转。如果只想改变滚动方向，请在「设置」里切换「自然滚动」。

## 手势

| 手机操作 | 电脑响应 |
| --- | --- |
| 单指滑动 | 移动指针 |
| 单指轻点或双击 | 左键单击或双击 |
| 长按约 0.42 秒后滑动，或双击第二下按住移动 | 拖动，抬手释放 |
| 双指轻点 | 右键单击 |
| 双指上下或左右滑动 | 垂直或水平滚动 |
| 三指轻点 | 鼠标中键 |
| 按住底部左键或右键，同时用另一根手指滑动 | 按住相应按键拖动 |

手机「设置」中可调整指针速度、自然滚动和点击振动。部分 Windows 应用不支持水平滚动。系统三指截图可能抢占三指操作。

## 暂停和重连

- **手机端**　连接时保持亮屏。点「暂停」、锁屏或切到后台会断开。点「恢复」或重新打开手机应用，仍在运行的电脑端会尝试重连。
- **电脑端**　最小化后在托盘运行，双击托盘图标可恢复。关闭窗口会退出程序。主动点「断开连接」后，需再次点「连接手机」。
- **地址变化**　电脑端点「停止连接」，改填手机显示的新地址，再点「连接手机」。保留已有配对即可。
- **更换设备**　一次只保存一组配对。先在手机「设置」中取消配对，在电脑端断开或停止连接后点「取消配对」，再按首次连接步骤操作。

## 常见问题

**一直连接不上**　请确认手机应用在前台，没有暂停或被系统使用时间限制挂起。访客网络、校园网的设备隔离和部分 VPN 可能阻挡局域网互访。请使用允许设备互访的网络。

**提示证书不匹配**　先核对手机地址和设备。若确实重装了手机端或更换了设备，请在两端取消配对后重新连接。

**普通窗口能操作，某个窗口没有响应**　系统安全桌面、锁屏、以管理员权限运行的窗口可能不接受普通用户进程的模拟鼠标输入。

## 连接与数据

Windows 主动连接手机 Wi-Fi 私有 IPv4 地址的 TCP 39761 端口，无需为电脑添加入站防火墙规则。移动、按键和滚动事件通过 TLS 1.2 传输。重连时电脑检查手机证书。手机私钥由 Android Keystore 管理，Windows 配对记录由当前用户的 DPAPI 保护，保存在 `%LOCALAPPDATA%\LanPad\pairing.bin`。断线时接收程序会尝试释放按住的鼠标键，突然断网时通常需要约 5 秒检测。

## 从源码构建

在 Windows 上准备 PowerShell 7、JDK 17 或 21 和系统自带的 .NET Framework 编译器。首次构建 Android 端时，脚本从 Google 下载 Android 35 平台及 Build Tools 35.0.1，检查 SHA-256 后缓存到 `.tools`。

```powershell
pwsh -NoProfile -File .\build-android.ps1
pwsh -NoProfile -File .\build-windows.ps1
```

输出为 `dist/LanPad.apk` 与 `dist/LanPad.exe`。如旧 EXE 正在运行，可指定 `-OutputDirectory build/windows` 输出到另一个目录。

**签名与升级**　自行构建时会生成独立的本机签名密钥，不能直接覆盖安装 GitHub 发布的 APK。请安全备份自己的 `.tools/lanpad-local.p12` 和签名口令。默认口令由系统随机生成并使用 Windows DPAPI 保存在 `.tools/lanpad-signing.dpapi`，仅当前电脑用户可解密。也可在构建前通过环境变量 `LANPAD_STORE_PASSWORD` 提供口令。不要将签名文件或口令提交到 Git。

已有本机签名后，可执行 `pwsh -NoProfile -File .\build-release.ps1`，在 `dist/release` 下生成两端程序、使用说明、ZIP 和 SHA-256 校验值。

### 可选的 USB 首次配对

这一步需要源码中的脚本和已授权的 ADB，仅适用于信任的电脑和手机。日常使用和普通无线配对不需要运行脚本。两端应未配对，先退出 Windows 程序，手机应用保持在前台等待连接。

```powershell
adb devices -l
pwsh -NoProfile -File .\pair-usb.ps1 -Serial "在此填入手机序列号"
```

脚本会检查指定的 USB 设备。配对信息通过仅允许 Android shell 用户访问的管道传输，电脑核验手机证书后经 Wi-Fi 完成连接。初始配对需在 20 秒内完成，成功后双方保存配对密钥。已配对时管道无法读出原密钥。可选参数 `-Verify` 会接收并统计 12 秒触控事件，期间不会把这些输入发送给桌面。

### 测试

```powershell
pwsh -NoProfile -File .\tests\test-gestures.ps1
pwsh -NoProfile -File .\tests\test-client.ps1
pwsh -NoProfile -File .\tests\test-mouse.ps1
```

手势测试覆盖方向变换、按键、拖动、双指滚动和误触处理。客户端测试使用 TLS 回环连接与独立配对文件。Win32 输入测试使用模拟输出，不移动真实指针。
