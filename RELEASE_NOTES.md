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
