@echo off
chcp 65001 >nul
cd /d "%~dp0"
echo 启动 ClipShot 电脑端服务...
python "%~dp0pc\clipshot_server.py"
pause
