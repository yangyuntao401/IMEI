# 字幕诊断

Debug 版启动后记录字幕诊断，主界面可停止或恢复。日志包含识别文本和翻译，保存在应用私有目录，不保存音频。Debug 日志也会写入带有 `CaptionTrace` 标签的 logcat。正式版默认关闭。

连接并授权 USB 调试后，可在 E 盘项目目录执行

```powershell
.\scripts\collect-caption-trace.ps1
python scripts/analyze-caption-trace.py .tmp/caption-device.jsonl --output .tmp/caption-report.md
```

分析报告默认使用最近一次外部音频捕获，列出用户标记前后的识别原文、断句、显示事件和时间。完整 JSONL 中还包含本地视频的 `local.display` 与 `asr.raw`。可用以下命令实时查看 Debug 日志

```powershell
.\scripts\watch-caption-trace.ps1
```

`elapsed_ms` 使用设备单调时钟，适合比较事件先后。`wall_ms` 是设备时间。外部字幕的 `start_ms` 和 `end_ms` 是捕获音频流中的时间，媒体会话位置另见 `media_position_ms`。本地视频的时间来自视频音轨。`token_times_ms` 相对于当前识别段，需加上 `stream_start_ms` 和 `segment_offset_ms`。媒体位置为空时，系统没有提供可用的媒体会话。

`overlay.render` 表示文字已赋给悬浮窗视图，系统实际绘制的屏幕帧可能稍晚。诊断日志不提供音频真值，识别准确率需要另行对照原声评估。停止诊断不会删除已有日志。应用私有目录中的日志达到约 16 MB 后轮转，最多保留当前和上一份。
