<div align="center">

[English](README.md) · [فارسی](README.fa.md) · [中文](README.zh.md) · [Русский](README.ru.md)

<img src="docs/veloce.svg" width="120" alt="Логотип Veloce" />

# Veloce

**Быстрый и современный VPN-клиент для Android на ядрах Hiddify (x-ray, sing-box), Aether (WARP), Psiphon и Tor.**

[![Последняя версия](https://img.shields.io/github/v/release/frank-vpl/Veloce?style=for-the-badge&label=Latest%20release&color=6d5df6)](https://github.com/frank-vpl/Veloce/releases/latest)
[![Загрузки](https://img.shields.io/github/downloads/frank-vpl/Veloce/total?style=for-the-badge&label=Downloads&color=00b894)](https://github.com/frank-vpl/Veloce/releases)
[![Android](https://img.shields.io/badge/Android-6.0%2B-3ddc84?style=for-the-badge&logo=android&logoColor=white)](https://github.com/frank-vpl/Veloce/releases/latest)
[![Лицензия](https://img.shields.io/badge/License-GPL--3.0-blue?style=for-the-badge)](LICENSE)

[![Звёзды](https://img.shields.io/github/stars/frank-vpl/Veloce?style=flat-square)](https://github.com/frank-vpl/Veloce/stargazers)
[![Форки](https://img.shields.io/github/forks/frank-vpl/Veloce?style=flat-square)](https://github.com/frank-vpl/Veloce/forks)
[![Задачи](https://img.shields.io/github/issues/frank-vpl/Veloce?style=flat-square)](https://github.com/frank-vpl/Veloce/issues)
[![Последний коммит](https://img.shields.io/github/last-commit/frank-vpl/Veloce?style=flat-square)](https://github.com/frank-vpl/Veloce/commits)

[Скачать](https://github.com/frank-vpl/Veloce/releases/latest) · [Начало работы](docs/Getting-Started.md) · [Документация](docs/README.md) · [Журнал изменений](CHANGELOG.md) · [Обсуждения](https://github.com/frank-vpl/Veloce/discussions) · [Veloce Desktop](https://github.com/frank-vpl/Veloce-Desktop)

</div>

---

## Главное

- **4 встроенных ядра** — Hiddify (x-ray, sing-box), Aether (WARP),
  Psiphon и Tor, без отдельной установки ядра
- **Универсальные цепочки** — любой конфиг может работать после или
  перед любым другим сохранённым конфигом, включая профили Aether,
  Psiphon и Tor
- **Тест реальной задержки** — настоящая задержка через прокси,
  до 32 серверов одновременно параллельно
- **Умная маршрутизация** — региональная маршрутизация со встроенными
  наборами geoip/geosite, свои правила и прокси для приложений
- **7 языков** — полная локализация интерфейса, включая поддержку
  справа налево для персидского и арабского

## Скриншоты

<div align="center">

<img src="docs/screenshots/home-dark.jpg" width="24%" alt="Главный экран Veloce, тёмная тема" />
<img src="docs/screenshots/servers.jpg" width="24%" alt="Серверы Veloce" />
<img src="docs/screenshots/routing.jpg" width="24%" alt="Маршрутизация Veloce" />
<img src="docs/screenshots/gps-spoofing.jpg" width="24%" alt="Руководство GPS Spoofing в Veloce" />

<img src="docs/screenshots/home-light-teal.jpg" width="24%" alt="Главный экран Veloce, светлая тема, бирюзовый акцент" />
<img src="docs/screenshots/home-light-blue.jpg" width="24%" alt="Главный экран Veloce, светлая тема, синий акцент" />
<img src="docs/screenshots/home-light-pink.jpg" width="24%" alt="Главный экран Veloce, светлая тема, розовый акцент" />
<img src="docs/screenshots/home-dark-pink.jpg" width="24%" alt="Главный экран Veloce, тёмная тема, розовый акцент" />

</div>

## О проекте

Veloce — нативный VPN-клиент для Android, написанный на Kotlin и
Jetpack Compose, с ядром
[Hiddify (x-ray, sing-box)](https://github.com/hiddify/hiddify-core)
v6.2.1 прямо внутри приложения и встроенным ядром
[Aether](https://github.com/CluvexStudio/Aether) v2.5.0 для профилей
Cloudflare WARP. Также в комплекте ядро Psiphon v2.0.44 и ядро Tor
0.4.9.18 для профилей Tor. Отдельная установка ядер не нужна;
установите APK и подключайтесь.

Он импортирует подписки и ссылки для обмена, измеряет реальную задержку
через прокси и направляет трафик умной маршрутизацией, включая
региональную маршрутизацию, как в Hiddify (x-ray, sing-box) (Иран,
Китай, Россия, Афганистан, Индонезия, Турция, Бразилия и другие), со
встроенными наборами правил geoip и geosite.

Ищете версию для компьютера? Посмотрите
[Veloce Desktop](https://github.com/frank-vpl/Veloce-Desktop) для
Windows, Linux и macOS.

## Возможности

### Подключение и ядра

- **Встроенные ядра Hiddify (x-ray, sing-box) v6.2.1 и Aether v2.5.0** — оба ядра внутри APK в виде нативных библиотек, скачиваются и проверяются по SHA-256 при сборке
- **Профили Aether WARP** — Добавить серверы → Aether: подключение через Cloudflare WARP без сервера и файла конфигурации; встроенное ядро [Aether](https://github.com/CluvexStudio/Aether) v2.5.0 (AGPL-3.0) регистрирует бесплатную идентичность и ищет шлюз (MASQUE / WireGuard / Gool / Gool classic / MASQUE-in-MASQUE), редактируется в любой момент карандашом в строке сервера. Недоступно на 32-битном x86, для которого нет официального бинарника Aether
- **Профили WireGuard, OpenConnect, OpenVPN, IKEv2, SSTP, MASQUE и Tailscale** — Добавить серверы → VPN: полная форма (ключи/адреса/разрешённые IP/поддержка соединения WireGuard; сервер, разновидность/транспорт, логин/пароль, группа аутентификации, идентификаторы, предварительный общий ключ, сертификаты CA/клиента, TLS-ключ OpenVPN; заголовок хоста/идентификатор/методы аутентификации/MPPE для SSTP; пользовательский MASQUE CONNECT-IP с версией HTTP, путём и адресами туннеля — ваш собственный MASQUE-сервер, отдельно от Aether WARP; ключ аутентификации/URL управления/имя хоста/выходной узел и параметры маршрутов Tailscale, идентичность узла хранится на устройстве), работающая как эндпоинты внутри ядра Hiddify (x-ray, sing-box) на всех ABI, редактируемая карандашом в строке сервера и удаляемая с экрана редактирования после подтверждения; файлы `.ovpn` (профиль `auth-user-pass` без сохранённых учётных данных спросит логин и пароль при подключении), strongSwan `.sswan`, Apple `.mobileconfig` и XML-профили AnyConnect импортируются со вкладок «Файл»/«Текст»
- 🌀 **Psiphon и цепочки прокси** — бесплатный Psiphon сам по себе или цепочка любого сервера (VLESS, VMess, Trojan, Shadowsocks, Hysteria2, TUIC, WireGuard, …), Tor или Aether перед/после Psiphon (явные направления **Tor после Psiphon** / **Psiphon после Tor**), сохранённым профилем Psiphon (при подключении никогда не спрашивается); страна выхода выбирается из локализованного списка
- 🧅 **Профили и цепочки Tor** — Добавить серверы → Tor: бесплатный Tor сам по себе (встроенный бинарник Tor 0.4.9.18; нет на 32-битном x86) или цепочки Tor → сервер, сервер → Tor, Psiphon после Tor, Tor после Psiphon, Aether после Tor, Tor после Aether (WARP), сохранённые профилем Tor; необязательные страна выхода и строки мостов — мосты obfs4, WebTunnel и Snowflake поддерживаются через встроенный lyrebird. Мосты необязательны — если Tor фильтруется в вашей сети, форма Tor может получить мосты автоматически (тип моста obfs4/WebTunnel/Snowflake/meek-azure/vanilla и флажок IPv6, как на bridges.torproject.org/options; если BridgeDB запросит капчу, Veloce не обходит её и переходит к публичным мостам Tor по умолчанию или просит решить её в браузере и вставить строки), а бесплатные строки мостов можно также получить у Telegram-бота проекта Tor [@GetBridgesBot](https://t.me/GetBridgesBot) (или кнопка **Открыть @GetBridgesBot в Telegram** в форме Tor) и вставить в профиль Tor
- 🔗 **Универсальные цепочки (1.0.61, завершено в 1.0.62)** — каждый конфиг может нести один необязательный второй хоп из собственной формы добавления/редактирования, **по умолчанию один**: этот конфиг после/перед любым другим сохранённым конфигом (все протоколы и эндпоинты, а также профили Aether, Psiphon и Tor — партнёр со своей цепочкой тоже показывается и в этой цепочке работает один как один хоп, его сохранённая цепочка не изменяется), включая Aether как выход после сервера/Tor через `--upstream` и явные направления **Psiphon после Tor** / **Tor после Psiphon** / **Aether после Tor** в формах Tor и Psiphon; заблокированные комбинации объясняются в форме ([docs/Chaining.md](docs/Chaining.md))
- **Режим службы VPN / Прокси** — Настройки → Режим службы: VPN (по умолчанию, туннель Android VpnService) или Прокси (без туннеля; локальный смешанный вход SOCKS5/HTTP на вашем порту, на который другие приложения указывают вручную), выбор и порт сохраняются между перезапусками
- **Смена сервера без отключения** — меняйте сервер во время подключения, переподключение автоматическое; новые серверы можно импортировать с любого экрана, даже будучи подключённым

### Серверы и импорт

- **Подписки и ссылки** — импорт профилей по URL или вставленной ссылке
- **Локальные подписки** — именованные группы без URL: создайте одну через **Серверы → Источники → Новая подписка → Локальная** (или **Внешняя ссылка** для URL подписки — откроется добавление серверов с предвыбранным типом URL) и добавляйте конфигурации по одной или списком (вставка, файл, QR, вручную, Aether, VPN, Psiphon, Tor); каждый локальный импорт спрашивает, к какой локальной подписке относится конфигурация; открытие **Серверов** сразу показывает подписку выбранной конфигурации (вкладку можно сменить в любой момент), а одинаковые имена серверов показываются как есть, без добавления номеров
- **Одна вкладка «Файл» для всего** — WireGuard/AmneziaWG `.conf`, OpenVPN `.ovpn`, `.txt`, `.json`, Clash `.yaml`/`.yml`, Base64, ссылки, SIP008 и файлы VPN-профилей определяются автоматически по содержимому. **Импорт Clash YAML**: вставьте или откройте конфигурацию Clash/Clash.Meta, и её записи `proxies` преобразуются автоматически (обычные типы прокси с параметрами TLS/транспорта); правила, группы и провайдеры Clash не импортируются — используйте правила маршрутизации и подписки Veloce, а для точного сохранения параметров — нативный JSON sing-box
- ✏️ **Ручное добавление и редактирование карандашом для всех протоколов** — эндпоинты WireGuard, OpenConnect, OpenVPN, IKEv2, SSTP, MASQUE, Tailscale, AmneziaWG, WARP и Tunnel и все прокси-протоколы (SSH, Juicity, Mieru, ShadowQUIC, Sudoku, TrustTunnel, DNSTT, MasterDNS, Soar, GooseRelay, Call, Bond, MASQUE (WARP), устаревший WireGuard и Xray) поле за полем, с Xray-транспортами (XHTTP, XDRIVE, mKCP, raw), FinalMask, мультиплексом RMUX и VLESS Encryption; каждый сервер (включая VLESS) редактируется на месте и удаляется с экрана редактирования после подтверждения
- **Тест реальной задержки** — унифицированная задержка, как в Hiddify, по умолчанию: запрос выполняется дважды по одному соединению через каждый сервер, показывается только второй (режим Cold и тесты URL/TCP/ICMP в настройках) (у профилей WireGuard, OpenConnect, OpenVPN, IKEv2, SSTP, MASQUE, Tailscale и Tor нет пинга/теста ни в одном режиме; Psiphon всегда использует URL-тест); групповой тест проверяет выбранное число серверов одновременно и параллельно (Settings → Real Delay → «Servers tested at once», 1–32, по умолчанию 32; каждый завершённый тест сразу освобождает место следующему серверу в очереди), быстрые серверы не ждут медленных, и каждый результат показывается сразу по получении; на главном экране пинг подключённого конфига показывается под кнопкой питания, и нажатие на него повторно тестирует этот конфиг

### Маршрутизация и приватность

- **Умная маршрутизация** — региональная маршрутизация (Иран, Китай, Россия, Афганистан, Индонезия, Турция, Бразилия, другие), режимы прямого подключения/прокси, встроенные наборы правил
- **Пользовательские правила маршрутизации** — Маршрутизация → Пользовательские правила: свои правила по суффиксу/ключевому слову домена, IP/CIDR, порту или диапазону, имени пакета Android и имени процесса (где поддерживается), каждое — прокси, напрямую или блокировка, с порядком (первое совпадение побеждает) и включением/отключением, до региональной маршрутизации
- **Прокси для каждого приложения** — выбор, какие приложения идут через туннель (Маршрутизация → Выбор приложений: все приложения, кроме выбранных, или только выбранные)
- **Экспорт/импорт прокси для приложений через буфер обмена** — Маршрутизация → Выбор приложений: **Экспорт в буфер обмена** копирует текущий режим и список выбранных приложений, а **Импорт из буфера обмена** восстанавливает их — для резервной копии или переноса того же списка на другой телефон. Формат совместим с v2rayNG, поэтому список, скопированный в v2rayNG (или другом клиенте V2Ray), импортируется в Veloce, и наоборот. См. [docs/Per-App-Proxy.md](docs/Per-App-Proxy.md)
- **Плитка быстрых настроек и виджет** — подключение и отключение выбранного сервера одним касанием, без открытия приложения; оба показывают текущее состояние и выбранный сервер, а если сначала нужно разрешение, пароль или предупреждение — открывают Veloce
- **Общий доступ LAN / Wi-Fi** — Маршрутизация → Общий доступ LAN: поделитесь прокси с другими устройствами — смешанный SOCKS5+HTTP, только SOCKS5 или только HTTP, свой порт, привязка ко всем интерфейсам или только к адресу LAN, необязательная аутентификация по логину/паролю, показ IP LAN и QR-код для настройки другого устройства; запуск/остановка переключателем (работает при подключении)
- **Подмена GPS (Android)** — Настройки → Подмена GPS (по умолчанию выключено). Руководство на семи языках, проверка разрешения на тестовые местоположения и приблизительные координаты выхода VPN для GPS, сетевых и поддерживаемых комбинированных источников Android/Google при подключении; восстанавливается при отключении/выключении. Подмена обнаружима и не является аппаратной подменой GPS. [Настройка и ограничения](docs/GPS-Spoofing.md)
- **Безопасное хранение** — профили хранятся в зашифрованном хранилище

### Удобство

- **Локация выхода на главном экране** — при подключении карточка выбранного сервера показывает флаг и город/страну выхода, запрашиваемые через туннель с ipwho.is с запасным freeipapi.com; после нахождения она сохраняется на всё соединение — переключение вкладок или приложений не запрашивает её заново, а при отключении или смене сервера она очищается
- 🌗 **Тёмная / светлая тема** — Настройки → Внешний вид, применяется во всём приложении (в том числе при подключении, без отключения) и запоминается, с читаемым контрастом акцента в обеих темах
- **7 языков** — полностью локализованный интерфейс, включая раскладку справа налево для персидского и арабского
- **Современный интерфейс Material 3** — чистый, быстрый, с акцентом на тёмную тему

## Протоколы

| Категория | Поддержка |
| --- | --- |
| Прокси | VLESS · VMess · Trojan · Shadowsocks · Hysteria · Hysteria2 · TUIC · ShadowTLS · AnyTLS · Snell · SSH · Naive · SOCKS · HTTP · Juicity · Mieru · ShadowQUIC · Sudoku · TrustTunnel · DNSTT · MasterDNS · Soar · GooseRelay · Call · Bond · MASQUE (WARP) · WireGuard (legacy) · Xray |
| VPN-эндпоинты | WireGuard · Tailscale · OpenConnect · OpenVPN · IKEv2 · SSTP · MASQUE · AmneziaWG · WARP · Tunnel |
| Psiphon | Psiphon (free, exit-country select, proxy chaining) |
| Tor | Tor (бесплатный, Tor Core 0.4.9.18 в комплекте, выбор страны выхода, мосты, цепочки прокси) |
| Транспорты | TCP · WebSocket · HTTPUpgrade · gRPC (custom path) · QUIC · Xray transports: XHTTP · XDRIVE · mKCP · raw · FinalMask · RMUX multiplex · Shadowsocks obfs plugin |
| Безопасность | TLS · REALITY · отпечаток uTLS |

## Скачать

Возьмите последний подписанный APK из
[GitHub Releases](https://github.com/frank-vpl/Veloce/releases/latest).
Veloce требует Android 6.0 (API 23) или новее. Выберите сборку для
вашего устройства:

| Сборка | Для кого |
| --- | --- |
| **arm64-v8a** | Большинство телефонов — начните с неё |
| **armeabi-v7a** | Старые 32-битные ARM-устройства |
| **x86_64** | Эмуляторы и Chromebook |
| **x86** | Устаревшие 32-битные x86-устройства (без Aether, Psiphon и Tor) |
| **universal** | Все архитектуры в одном APK |

> Перед установкой сверьте загрузку с контрольными суммами SHA-256,
> публикуемыми с каждым релизом.

## Начало работы

1. **Скачайте и установите** APK для вашего устройства из
   [последнего релиза](https://github.com/frank-vpl/Veloce/releases/latest)
   (arm64-v8a для большинства телефонов).
2. **Добавьте сервер** — импортируйте URL подписки, ссылку, файл или
   QR-код, добавьте конфиг вручную или создайте бесплатный профиль
   Aether (WARP), Psiphon или Tor, которому не нужен ваш сервер.
3. **Выберите и подключитесь** — запустите тест реальной задержки, чтобы
   найти самый быстрый сервер, выберите его и нажмите кнопку питания.
   После подключения на главном экране появятся флаг и город/страна выхода.

Подробности — в полном
[руководстве по началу работы](docs/Getting-Started.md) и
[документации](docs/README.md).

## Сборка из исходников

Требования: JDK 17, Android SDK platform 37.

```bash
export ANDROID_HOME=/path/to/android-sdk
bash build.sh
```

Скрипт скачивает библиотеку ядра Hiddify (x-ray, sing-box) в
`app/libs/hiddify-core.aar` и бинарники ядра Aether в
`app/src/main/jniLibs/<abi>/libaether.so` (с проверкой SHA-256, arm64-v8a /
armeabi-v7a / x86_64), запускает тесты Kotlin и собирает APK.

Сборка, тесты, подпись и публикация релизов выполняются в CI на
GitHub Actions; см. `.github/workflows/android.yml`.

## Технологии

- **Интерфейс** — Kotlin · Jetpack Compose · Material 3
- **Ядра** — Hiddify (x-ray, sing-box) · Aether (WARP) · Psiphon · Tor
- **Сеть** — OkHttp · coroutines
- **Сборка** — Gradle · GitHub Actions

## Разработчик

**Hossein Pira** — Telegram [@h3dev](https://t.me/h3dev) · GitHub [@frank-vpl](https://github.com/frank-vpl) · h3dev.pira@gmail.com

Вопросы и идеи приветствуются в
[обсуждениях](https://github.com/frank-vpl/Veloce/discussions), а ошибки
можно сообщить как [задачу](https://github.com/frank-vpl/Veloce/issues).

## Лицензия

Veloce — свободное программное обеспечение под лицензией
[GNU General Public License v3.0](LICENSE). Движок туннелирования —
[Hiddify (x-ray, sing-box) core](https://github.com/hiddify/hiddify-core);
каждый сторонний компонент и текст его лицензии перечислены в
[licenses/README.md](licenses/README.md). Изменения в каждой версии см.
в [CHANGELOG.md](CHANGELOG.md).
