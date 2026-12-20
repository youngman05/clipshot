@echo off
chcp 65001 >nul
echo 正在检查 USB 连接的平板并建立端口转发 (18765)...
adb devices
adb reverse tcp:18765 tcp:18765
if %errorlevel%==0 (
    echo [成功] USB 通道已建立，平板上填 127.0.0.1:18765 即可秒连！
) else (
    echo [失败] 请先在华为平板上开启“开发者选项 -> USB 调试”，并允许此电脑调试。
)
pause
