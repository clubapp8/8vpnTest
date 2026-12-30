### Lantern (first version)

- New **Lantern** button next to WARP and OpenRung. The server is automatic or chosen by location, also while connected. Not available on x86_64. Shows the data left today under the button, and notifies you once when it is used up, with buttons to switch to OpenRung, WARP or Psiphon. Optionally switches by itself, in the order you set in Settings, and returns to Lantern when the data is renewed. Choose full tunnel or smart routing. Settings has a Lantern section with ad blocking and an option to send direct sites through Lantern too. You can sign in with your own Lantern account (email and password only; no Google or Apple sign-in). The home screen widgets show the data left on the Lantern route.
- New and untested on devices: please report problems.

### Lantern (نسخه‌ی اول)

- دکمه‌ی جدید **Lantern** کنار WARP و OpenRung. سرور خودکار است یا از روی لوکیشن انتخاب می‌شود (هنگام اتصال هم). روی x86_64 در دسترس نیست. حجم باقی‌مانده‌ی امروز زیر دکمه نمایش داده می‌شود و با تمام شدن آن یک بار اعلان می‌آید و با دکمه‌ها می‌توانید به OpenRung، WARP یا Psiphon بروید. به دلخواه، با ترتیبی که در تنظیمات می‌چینید خودکار جابه‌جا می‌شود و با تازه شدن حجم به Lantern برمی‌گردد. حالت «همه از تونل» یا «مسیریابی هوشمند» قابل انتخاب است. در تنظیمات، بخش Lantern گزینه‌ی مسدود کردن تبلیغات و رد کردن سایت‌های مستقیم از Lantern را دارد. با حساب Lantern خودتان هم می‌توانید وارد شوید (فقط ایمیل و رمز؛ ورود با Google یا Apple ندارد). ویجت‌های صفحه‌ی خانه‌ی گوشی در مسیر Lantern حجم باقی‌مانده را نشان می‌دهند.
- جدید است و روی دستگاه تست نشده؛ مشکل‌ها را گزارش کنید.

### New route: Aether → OpenRung

- Aether connects first; OpenRung then reaches its broker and relays through it. Choose it under Aether → Route.
- New and untested on devices: please report problems.

### مسیر جدید: Aether → OpenRung

- اول Aether وصل می‌شود و بعد OpenRung از داخل آن به broker و رله‌ها می‌رسد. از بخش Aether ← مسیر انتخابش کنید.
- جدید است و روی دستگاه تست نشده؛ مشکل‌ها را گزارش کنید.

### OpenRung (first version)

- New **OpenRung** button: connects through OpenRung volunteer relays. The location is automatic, or choose a country or a single relay (with search and recent choices), also while connected.
- Settings has an OpenRung section: custom broker, IPv4 first, how often the relay list is refreshed, and reset. Not available on x86_64. To share with other devices, use “share all”.
- New and untested on devices: please report problems.

### OpenRung (نسخه‌ی اول)

- دکمه‌ی جدید **OpenRung**: اتصال از طریق رله‌های داوطلبانه‌ی OpenRung. لوکیشن خودکار است، یا کشور یا یک رله‌ی مشخص را انتخاب کنید (با جستجو و انتخاب‌های اخیر)، هنگام اتصال هم.
- بخش OpenRung در تنظیمات: broker دلخواه، اولویت با IPv4، فاصله‌ی تازه‌سازی فهرست رله‌ها و بازنشانی. روی x86_64 در دسترس نیست. برای اشتراک با دستگاه‌های دیگر از «share all» استفاده کنید.
- جدید است و روی دستگاه تست نشده؛ مشکل‌ها را گزارش کنید.

### Home screen

- The cores are in two rows: Aether, Psiphon, Tor, Firefox; then WARP, OpenRung, Lantern.
- All WARP options moved to Settings → WARP. The home screen keeps the status and device registration, transport, scan, and a button to all settings.

### صفحه‌ی اصلی

- هسته‌ها در دو ردیف‌اند: Aether، Psiphon، Tor، Firefox؛ سپس WARP، OpenRung، Lantern.
- همه‌ی گزینه‌های WARP به تنظیمات ← WARP رفت. در صفحه‌ی اصلی وضعیت و ثبت دستگاه، Transport، Scan و دکمه‌ی همه‌ی تنظیمات مانده است.

### WARP · MASQUE core completed

- `warpcore` now has TLS fingerprints for HTTP/2 (Chrome, Firefox, Safari, iOS, Edge), ECH, ClientHello fragmentation, an automatic server-name list, a gateway scan with quick reconnect, a data check before the tunnel counts as up, health checks, re-registration on 401/403, SOCKS5 UDP ASSOCIATE and an optional HTTP proxy.
- WARP now runs on **Aether by default**, with the same MASQUE settings ZedSecure sends (base server name `www.chess.com`, its TLS fingerprint presets, ECH, fragmentation, scan modes). The standalone Go core stays as a second engine (in the app: TCP and SOCKS5 only).
- The build is pinned to Go 1.26 and a fixed gVisor commit, which fixes the build errors (`connectip.Dial`, `AddressWithPrefix`).

### هسته‌ی WARP · MASQUE کامل شد

- `warpcore` حالا اثرانگشت TLS برای HTTP/2 ‏(Chrome، Firefox، Safari، iOS، Edge)، ECH، تکه‌تکه‌کردن ClientHello، فهرست خودکار نام سرور، جست‌وجوی گیت‌وی با اتصال سریع، بررسی داده پیش از «وصل» شمردن تونل، health check، ثبت دوباره هنگام ۴۰۱/۴۰۳، UDP ASSOCIATE در SOCKS5 و پروکسی HTTP اختیاری دارد.
- WARP حالا **به‌طور پیش‌فرض روی Aether** اجرا می‌شود، با همان تنظیمات MASQUE که ZedSecure می‌فرستد (نام پایه‌ی `www.chess.com`، پروفایل‌های اثرانگشت TLS، ECH، fragment و حالت‌های اسکن). هسته‌ی Go به‌عنوان موتور دوم می‌ماند (در برنامه: فقط TCP و SOCKS5).
- ساخت روی Go 1.26 و یک commit ثابت از gVisor قفل شد که خطاهای ساخت (`connectip.Dial` و `AddressWithPrefix`) را برطرف می‌کند.

### Clubflare removed, WARP · MASQUE added

- The Clubflare core (Cloudflare Worker accounts) is gone, with its settings, clean-IP tools and backup.
- New core **WARP · MASQUE** (`warpcore/`): register a WARP device once on the Home screen, then connect.
- New and untested on devices: please report problems.

### Clubflare حذف شد، WARP · MASQUE اضافه شد

- هسته‌ی Clubflare (اکانت‌های Cloudflare Worker) با تنظیمات، ابزار IP تمیز و پشتیبان‌گیری‌اش حذف شد.
- هسته‌ی جدید **WARP · MASQUE** (‏`warpcore/`): یک بار در صفحه‌ی اصلی دستگاه WARP را ثبت کنید و وصل شوید.
- جدید است و روی دستگاه تست نشده؛ مشکل‌ها را گزارش کنید.
