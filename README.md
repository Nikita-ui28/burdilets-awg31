# Burdilets — AWG 3.1 Local Proxy (Android)

Универсальный Android-проект (`arm64-v8a`, `armeabi-v7a`, `x86_64`), который:
- импортирует конфигурации **AmneziaWG 3.1 / 2.0 / 1.x / WireGuard** в формате `.conf` (через файл или вставку текста),
- валидирует и распознаёт все поля профиля **AWG 3.1**: `HeaderProtectionKey`, `ContentPaddingAddition`, `DisableCookies`, `RandomTrailers`, `Jc/Jmin/Jmax`, `S1–S4`, `H1–H4`, `I1–I5`,
- поднимает локальный **HTTP/HTTPS (CONNECT) прокси** на `127.0.0.1:10808` (порт настраивается) в режиме Foreground Service,
- поддерживает локальный **SOCKS5 TCP CONNECT**-прокси на тот же выбранный порт,
- проверяет доступность **YouTube** (`youtube.com/generate_204`, `youtube.com`, `i.ytimg.com/generate_204`) именно **через этот локальный прокси** с замером задержки и HTTP-кодов.

## Важно про ядро туннеля AWG 3.1

В проекте реализован модульный интерфейс `AwgTunnelEngine` (`app/src/main/java/com/awg31/proxy/proxy/AwgTunnelEngine.kt`).
- По умолчанию используется `LocalHttpProxyEngine` — локальный HTTP CONNECT прокси на `127.0.0.1:<port>`.
- Чтобы направлять весь трафик прокси непосредственно через **шифрованный AWG 3.1 userspace-туннель**, соберите `amneziawg-go` (с поддержкой AWG 3.1 и `netstack`) в `.aar` через `gomobile bind`, положите его в `app/libs/` и замените `Socket()` в `LocalHttpProxyEngine` на `DialContext()` из `.aar`.

## Как собрать универсальный APK

### Вариант 1: GitHub Actions (без Android Studio)
1. Загрузите содержимое папки `awg31-proxy-android/` в репозиторий GitHub.
2. Откройте вкладку **Actions** → **Build Universal APK** → **Run workflow**.
3. Скачайте готовый `app-debug.apk` из раздела **Artifacts**.

### Вариант 2: Android Studio
1. Откройте папку `awg31-proxy-android/` в Android Studio (Hedgehog / Jellyfish или новее).
2. Выполните **Build → Build Bundle(s) / APK(s) → Build APK(s)**.
3. Универсальный APK появится в `app/build/outputs/apk/debug/app-debug.apk`.
