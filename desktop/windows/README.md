# browserOS for Windows

The shared pure-Java core (`browseros-core.jar`) builds and runs natively on Windows (JDK 17+):

```bat
desktop\windows\build-windows-core.bat
java -jar desktop\build\browseros-core.jar --filters common\assets\light.txt
```

It exposes the same JSON-lines `stdin`/`stdout` protocol used by the macOS app (`desktop/macos/`), ready to pair with a Windows WebView2 (WinUI 3 / Tauri) or Compose Multiplatform + JCEF shell. Bookmarks persist to `%APPDATA%\browserOS\bookmarks.json`.
