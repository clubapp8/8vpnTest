### OpenRung, Lantern additions and a reworked Home screen

- New **OpenRung** core (Aether, Psiphon, Tor and the others stay): connect automatically, or pick a country or relay. Settings has a custom broker, IPv4 preference, list refresh interval and reset. Not available on x86_64.
- **Lantern**: sign in with email and password, ad blocking, a notification when the data is used up, and optional automatic switching to another route and back.
- Home screen: two rows of core tabs, with separate **Aether** and **Aether 2** tabs. Psiphon, Tor and WARP can use either Aether build. Flags next to locations.
- Location buttons under Connect for Psiphon and Firefox, and an "all settings" button under each core.
- A reset button for Core and protocol, Psiphon, Tor, Firefox and WARP settings.
- New button at the top: share everything on one address (SOCKS5 + HTTP), switched on and off without disconnecting.
- New and not fully tested on devices: please report problems.

### OpenRung، امکانات تازه‌ی Lantern و صفحه‌ی اصلی جدید

- هسته‌ی جدید **OpenRung**: اتصال خودکار یا انتخاب کشور و رله. در تنظیمات، Broker سفارشی، اولویت IPv4، فاصله‌ی تازه‌سازی فهرست و بازنشانی دارد. روی x86_64 در دسترس نیست.
- **Lantern**: ورود با ایمیل و رمز، مسدود کردن تبلیغات، اعلان تمام شدن حجم و جابه‌جایی خودکار (اختیاری) به مسیر دیگر و برگشت.
- صفحه‌ی اصلی: دو ردیف دکمه‌ی هسته، با دکمه‌های جدای **Aether** و **Aether 2**. در Psiphon، Tor و WARP می‌توان هر دو نسخه را انتخاب کرد. کنار لوکیشن‌ها فلگ آمده است.
- دکمه‌ی انتخاب لوکیشن زیر دکمه‌ی اتصال برای Psiphon و Firefox، و دکمه‌ی «همه‌ی تنظیمات» زیر هر هسته.
- دکمه‌ی ریست برای تنظیمات «هسته و پروتکل»، Psiphon، Tor، Firefox و WARP.
- دکمه‌ی جدید بالای صفحه: اشتراک همه‌چیز روی یک آدرس (SOCKS5 + HTTP)، با روشن و خاموش شدن بدون قطع اتصال.
- جدید است و کامل روی دستگاه تست نشده؛ مشکل‌ها را گزارش کنید.

### Lantern (first version)

- New **Lantern** button next to WARP and OpenRung. The server is automatic or chosen by location, also while connected. Not available on x86_64. Shows the data left today under the button, and notifies you once when it is used up, with buttons to switch to OpenRung, WARP or Psiphon. Optionally switches by itself, in the order you set in Settings, and returns to Lantern when the data is renewed. Choose full tunnel or smart routing. Settings has a Lantern section with ad blocking and an option to send direct sites through Lantern too.
- New and untested on devices: please report problems.

### Lantern (نسخه‌ی اول)

- دکمه‌ی جدید **Lantern** کنار WARP و OpenRung. سرور خودکار است یا از روی لوکیشن انتخاب می‌شود (هنگام اتصال هم). روی x86_64 در دسترس نیست. حجم باقی‌مانده‌ی امروز زیر دکمه نمایش داده می‌شود و با تمام شدن آن یک بار اعلان می‌آید و با دکمه‌ها می‌توانید به OpenRung، WARP یا Psiphon بروید. به دلخواه، با ترتیبی که در تنظیمات می‌چینید خودکار جابه‌جا می‌شود و با تازه شدن حجم به Lantern برمی‌گردد. حالت «همه از تونل» یا «مسیریابی هوشمند» قابل انتخاب است. در تنظیمات، بخش Lantern گزینه‌ی مسدود کردن تبلیغات و رد کردن سایت‌های مستقیم از Lantern را دارد.
- جدید است و روی دستگاه تست نشده؛ مشکل‌ها را گزارش کنید.

### New route: Aether → OpenRung

- Aether connects first; OpenRung then reaches its broker and relays through it. Choose it under Aether → Route.
- New and untested on devices: please report problems.

### مسیر جدید: Aether → OpenRung

- اول Aether وصل می‌شود و بعد OpenRung از داخل آن به broker و رله‌ها می‌رسد. از بخش Aether ← مسیر انتخابش کنید.
- جدید است و روی دستگاه تست نشده؛ مشکل‌ها را گزارش کنید.

### WARP · MASQUE core completed

- `warpcore` now has TLS fingerprints for HTTP/2 (Chrome, Firefox, Safari, iOS, Edge), ECH, ClientHello fragmentation, an automatic server-name list, a gateway scan with quick reconnect, a data check before the tunnel counts as up, health checks, re-registration on 401/403, SOCKS5 UDP ASSOCIATE and an optional HTTP proxy.
- The WARP tab now runs on **Aether by default**, with the same MASQUE settings ZedSecure sends (base server name `www.chess.com`, its TLS fingerprint presets, ECH, fragmentation, scan modes). The standalone Go core stays as a second engine.
- The WARP tab shows the new options. The build is pinned to Go 1.26 and a fixed gVisor commit, which fixes the build errors (`connectip.Dial`, `AddressWithPrefix`).

### هسته‌ی WARP · MASQUE کامل شد

- `warpcore` حالا اثرانگشت TLS برای HTTP/2 ‏(Chrome، Firefox، Safari، iOS، Edge)، ECH، تکه‌تکه‌کردن ClientHello، فهرست خودکار نام سرور، جست‌وجوی گیت‌وی با اتصال سریع، بررسی داده پیش از «وصل» شمردن تونل، health check، ثبت دوباره هنگام ۴۰۱/۴۰۳، UDP ASSOCIATE در SOCKS5 و پروکسی HTTP اختیاری دارد.
- تب WARP حالا **به‌طور پیش‌فرض روی Aether** اجرا می‌شود، با همان تنظیمات MASQUE که ZedSecure می‌فرستد (نام پایه‌ی `www.chess.com`، پروفایل‌های اثرانگشت TLS، ECH، fragment و حالت‌های اسکن). هسته‌ی Go به‌عنوان موتور دوم می‌ماند.
- تب WARP گزینه‌های جدید را نشان می‌دهد. ساخت روی Go 1.26 و یک commit ثابت از gVisor قفل شد که خطاهای ساخت (`connectip.Dial` و `AddressWithPrefix`) را برطرف می‌کند.

### Clubflare removed, WARP · MASQUE added

- The Clubflare core (Cloudflare Worker accounts) is gone, with its settings, clean-IP tools and backup.
- New fifth core **WARP · MASQUE** (`warpcore/`): register a WARP device once on the Home screen, then connect. TCP only, SOCKS5 only.
- New and untested on devices: please report problems.

### Clubflare حذف شد، WARP · MASQUE اضافه شد

- هسته‌ی Clubflare (اکانت‌های Cloudflare Worker) با تنظیمات، ابزار IP تمیز و پشتیبان‌گیری‌اش حذف شد.
- هسته‌ی پنجم جدید **WARP · MASQUE** (‏`warpcore/`): یک بار در صفحه‌ی اصلی دستگاه WARP را ثبت کنید و وصل شوید. فقط TCP و فقط SOCKS5.
- جدید است و روی دستگاه تست نشده؛ مشکل‌ها را گزارش کنید.
