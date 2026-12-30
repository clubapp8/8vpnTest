<div align="center">

<img src="banners/github-banner-fa.png" alt="8 VPN" width="100%">

**[English](README.md) · فارسی · [日本語](README.ja.md)**

[![Latest release](https://img.shields.io/github/v/release/clubapp8/8vpn?label=latest%20release&logo=github)](https://github.com/clubapp8/8vpn/releases/latest)
[![Telegram](https://img.shields.io/badge/Telegram-@Clubapp8-26A5E4?logo=telegram&logoColor=white)](https://t.me/Clubapp8)
[![License](https://img.shields.io/badge/license-AGPL--3.0-blue)](LICENSE)
![Version](https://img.shields.io/badge/version-8.11-brightgreen)
![Platform](https://img.shields.io/badge/platform-Android%208%2B-3DDC84?logo=android&logoColor=white)
![UI](https://img.shields.io/badge/UI-Jetpack%20Compose-4285F4?logo=jetpackcompose&logoColor=white)

</div>

---

<div dir="rtl" align="right">

# 8 VPN — فارسی

یک کلاینت سبک VPN برای اندروید، ساخته‌شده روی هسته‌ی **Aether**، در کنار **Psiphon**، **Tor**، **Firefox VPN**، **OpenRung**، **Lantern** و **WARP**. موتور پیش‌فرض TUN کتابخانه‌ی **sing-box** (libbox) است و **hev-socks5-tunnel** جایگزین آن.
با Jetpack Compose و Material 3، پیش‌فرض تیره، با رابط فارسی (راست‌به‌چپ) و انگلیسی.

📢 کانال تلگرام: <https://t.me/Clubapp8>

## آخرین ریلیز

⬇️ **[دانلود آخرین نسخه](https://github.com/clubapp8/8vpn/releases/latest)**: آخرین ریلیز گیت‌هاب باز می‌شود و فایل‌های APK در بخش *Assets* هستند.

## امکانات

- **Firefox VPN** (جدید در ۸.۸): هسته‌ی چهارم کنار Aether، Psiphon و Tor. با اکانت رایگان Firefox خودتان وارد می‌شوید (برنامه برای ساختن آن به <https://accounts.mozilla.org>، <https://accounts.firefox.com> و یک ایمیل موقت، <https://boomlify.com>، لینک می‌دهد). سرور: خودکار، سریع یا کشوری که انتخاب کنید. هم تنها کار می‌کند (**Firefox**) و هم پشت Aether (**Aether ← Firefox**: به Mozilla از طریق Aether وصل می‌شود و در این حالت از HTTP/2 استفاده می‌شود)، با همان گزینه‌های سرور خودکار / سریع / کشور انتخابی.
  - **ورود با مرورگر**: اگر فرم ورود رد شود (بررسی امنیتی Mozilla، شبکه‌ی مسدود، اکانت Google/Apple)، برنامه صفحه‌ی ورود خود Mozilla را داخل برنامه باز می‌کند؛ دکمه‌ای زیر فرم هم هر زمان آن را باز می‌کند. رمز عبور هرگز به برنامه نمی‌رسد.
  - **مدیریت اکانت‌ها**: ترتیب (بالا/پایین)، روشن یا خاموش کردن هر اکانت، به‌روزرسانی اطلاعات آن، «استفاده از همین حالا» هنگام اتصال و درصدی از دیتا که بعد از آن اکانت بعدی جایگزین می‌شود.
  - **نمودار مصرف روزانه** برای هر اکانت (یا همه با هم، ۷ یا ۳۰ روز)، بر اساس دیتای باقی‌مانده‌ی هر اکانت. میله‌های روشن که روی یک Canvas ساده کشیده می‌شوند.
  - **هشدار کم‌شدن دیتا**: وقتی مصرف یک اکانت از درصد انتخابی شما (پیش‌فرض ۹۰٪) بگذرد و وقتی اکانت فعال عوض شود، اعلان می‌آید. اعلان دائمی هم دیتای باقی‌مانده را نشان می‌دهد.
  - **پشتیبان‌گیری و بازیابی** اکانت‌ها بین دستگاه‌ها: با انتخابگر فایل سیستم ذخیره می‌شود و با رمزی که خودتان می‌گذارید قفل است (AES-256-GCM).
- **WARP · MASQUE** (جایگزین Clubflare): هسته‌ی پنجم، `warpcore` (سورس در `warpcore/`)، یک هسته‌ی Go مستقل که از طریق MASQUE (‏CONNECT-IP روی HTTP/3) به Cloudflare WARP وصل می‌شود. یک بار در صفحه‌ی اصلی **ثبت دستگاه WARP** را بزنید؛ دستگاه روی گوشی ذخیره می‌شود. گیت‌وی `IP:port` و نام سرور TLS اختیاری است. فقط **TCP** را عبور می‌دهد و فقط SOCKS5 دارد (بدون پروکسی HTTP). جدید است و هنوز روی دستگاه تست نشده.
- **Lantern**: سرور خودکار یا لوکیشن دلخواه، «همه از تونل» یا «مسیریابی هوشمند»، مسدود کردن تبلیغات و ورود با حساب Lantern (ایمیل و رمز). یک نوار، حجم مصرف‌شده و کل را نشان می‌دهد؛ با تمام شدن حجم اعلان می‌آید و جابه‌جایی خودکار به مسیر دیگر هم اختیاری است. جدید است؛ مشکل‌ها را گزارش کنید. روی x86_64 در دسترس نیست.
- **OpenRung**: اتصال خودکار یا انتخاب کشور و رله، با Broker سفارشی، اولویت IPv4 و تنظیم فاصله‌ی تازه‌سازی فهرست. به‌تنهایی یا پشت Aether (**Aether → OpenRung**) کار می‌کند. جدید است؛ مشکل‌ها را گزارش کنید. روی x86_64 در دسترس نیست.
- **دو حالت**: VPN (کل دستگاه از تونل رد می‌شود) یا فقط پروکسی (یک SOCKS5 محلی و در صورت نیاز پروکسی HTTP). انتخاب حالت VPN / پروکسی و مسیر در **تنظیمات** است تا صفحه‌ی اصلی ساده بماند.
- **تب‌های هسته در صفحه‌ی اصلی**: ردیف اول Aether، ‏Aether 2، ‏Psiphon و Tor؛ ردیف دوم Firefox، ‏OpenRung، ‏Lantern و WARP. برای عوض کردن هسته اول اتصال را قطع کنید.
- **انتخاب لوکیشن برای OpenRung و Lantern**: دکمه‌ای زیر دکمه‌ی اتصال، فهرستی قابل جست‌وجو و دسته‌بندی‌شده بر اساس کشور باز می‌کند و حالت پیش‌فرض خودکار است. در OpenRung رله‌های تکی و انتخاب‌های اخیر هم نمایش داده می‌شوند.
- **انتخاب مسیر**: Aether، Aether ← Psiphon، Aether ← Tor، فقط Psiphon، فقط Tor و مسیرهای معکوس (Psiphon ← MASQUE و Tor ← MASQUE). همچنین Aether ← Firefox، ‏Aether → OpenRung، و Firefox، ‏OpenRung، ‏Lantern یا WARP به‌تنهایی.
  پروتکل‌های Aether: MASQUE، WireGuard، WARP-in-MASQUE (Gool)، WARP-in-WARP (Gool classic) و MASQUE-in-MASQUE. برای Psiphon انتخاب منطقه و حالت و برای Tor گزینه‌های بریج هست، از جمله **بریج دلخواه** (خط‌های obfs4 و webtunnel در یک کادر اسکرول‌شونده با اندازه‌ی ثابت، و دکمه‌ای برای گرفتن بریج از ربات تلگرام @GetBridgesBot و چسباندن آن).
- **اتصال مجدد هوشمند**: اگر هسته از کار بیفتد، پینگ‌ها شکست بخورند یا شبکه عوض شود (وای‌فای ↔ دیتای موبایل) دوباره وصل می‌شود؛ یا با اسکن تازه‌ی گیت‌وی تلاش می‌کند یا سریع به آخرین گیت‌وی سالم برمی‌گردد.
- **اندپوینت دلخواه**: گیت‌وی خودتان را به‌صورت `IP:port` (پرش بیرونی و داخلی) بدهید تا اسکن انجام نشود.
- **اشتراک‌گذاری پروکسی با دستگاه‌های دیگر**: از طریق هات‌اسپات یا USB tethering، لپ‌تاپ یا گوشی دیگر می‌تواند از SOCKS5 / HTTP گوشی استفاده کند. بخش *اشتراک SOCKS5 و HTTP* همه‌ی آدرس‌های قابل اتصال را در یک کادر نشان می‌دهد (با لمس کپی می‌شود) و برای HTTP روی همین گوشی و روی دستگاه‌های دیگر کلید جداگانه دارد.
- **یک آدرس برای همه‌چیز**: گزینه‌ی *اشتراک همه‌چیز روی یک آدرس* یک پورت واحد (پیش‌فرض `1830`) برای SOCKS5 و HTTP می‌دهد که همیشه **خروجی نهایی** حالت متصل‌شده را شیر می‌کند. برای اشتراک **OpenRung** و **Lantern** با دستگاه‌های دیگر از همین گزینه استفاده کنید، چون پروکسی خود آن‌ها فقط روی همین گوشی گوش می‌دهد.
- **تونل‌سازی انتخابی (Split tunneling)**: فقط برنامه‌های انتخاب‌شده یا همه به‌جز آن‌ها.
- **قوانین مسیریابی**: فهرست بلاک و فهرست مستقیم (دامنه، IP، CIDR، پورت)، DNS دلخواه داخل تونل و پروکسی بالادستی (`socks5://` یا `http://`).
- **توقف و ادامه**: دکمه‌ی Stop فقط VPN را خاموش می‌کند و هسته روشن می‌ماند، پس Start فوری ادامه می‌دهد.
- **تنظیمات دقیق**: سطح اسکن، پروفایل مبهم‌سازی، نسخه‌ی IP، پروفایل کارایی، MTU و بافر TCP، فاصله و تعداد خطای پینگ، تعداد و فاصله‌ی تلاش‌های اتصال و آرگومان‌های اضافه‌ی Aether.
- **اطلاعات زنده**: پینگ، سرعت دانلود و آپلود، سرعت لینک، IP خروجی همراه با پرچم کشور، دلیل آخرین قطع شدن و لاگ‌هایی که می‌توانید کپی یا ارسال کنید.
- **بررسی آپدیت**: از صفحه‌ی About آخرین ریلیز گیت‌هاب را چک می‌کند و خودش چیزی دانلود یا نصب نمی‌کند.
- **تنظیمات تاشو**: General، Split tunneling، Core and protocol، Routing، Psiphon، Tor، اشتراک SOCKS5 و HTTP، Advanced و Clear cache هرکدام بخش جداگانه دارند و دکمه‌ی لاگ‌ها بالای تنظیمات است.
- **ویجت صفحه‌ی اصلی** (وصل / قطع، دیتای باقی‌مانده، نمودار کوچک ۷ روزه) و **میان‌بر با نگه‌داشتن آیکون برنامه** که وصل یا قطع می‌کند.
- کاشی تنظیمات سریع (وصل و قطع VPN از نوار اعلان‌ها)، اجرا هنگام بوت، میان‌بر مجوز باتری، رنگ پویا (اندروید ۱۲+)، تم تیره و روشن.
- رابط فارسی و انگلیسی با پشتیبانی کامل از راست‌به‌چپ.

## تصاویر برنامه

<p align="center">
  <img src="screenshots/01-home.jpg" width="180" alt="صفحه‌ی اصلی، متصل">
  <img src="screenshots/02-settings.jpg" width="180" alt="بخش‌های تنظیمات">
  <img src="screenshots/03-share.jpg" width="180" alt="اشتراک SOCKS5 و HTTP">
  <img src="screenshots/04-light-theme.jpg" width="180" alt="تم روشن">
  <img src="screenshots/05-about.jpg" width="180" alt="درباره">
</p>

## نحوه‌ی کار

</div>

```
حالت VPN:        apps -> VpnService (TUN) -> sing-box (gVisor stack) -> SOCKS5 127.0.0.1:1819 -> Aether / Psiphon / Tor / OpenRung / Lantern -> internet
فقط پروکسی:      apps -> SOCKS5 127.0.0.1:1819 (or HTTP 127.0.0.1:1822) -> Aether / Psiphon / Tor / OpenRung / Lantern -> internet
```

<div dir="rtl" align="right">

پورت‌ها: SOCKS5 روی `1819` (قابل تغییر)، Tor روی `1820`، Psiphon روی `1821` و HTTP اختیاری روی `1822` (قابل تغییر) و آدرس واحد اشتراکی روی `1830` (قابل تغییر؛ پیش‌فرض روی `0.0.0.0` گوش می‌دهد). OpenRung و Lantern، ‏SOCKS5 و HTTP را با هم روی پورت SOCKS5 و فقط روی `127.0.0.1` ارائه می‌دهند. در Aether → OpenRung، ‏Aether به‌صورت داخلی از پورت `1823` استفاده می‌کند.

**موتورهای TUN** (تنظیمات ← موتور VPN):

- **sing-box** (پیش‌فرض): DNS را خود sing-box جواب می‌دهد (DNS روی TCP از طریق پروکسی). برای Psiphon و Tor، UDP غیر از DNS فوراً رد می‌شود تا برنامه‌ها از QUIC به TCP برگردند.
- **hev-socks5-tunnel**: جایگزین سبک. اگر کتابخانه‌ی sing-box نباشد یا اجرا نشود، برنامه خودکار به آن برمی‌گردد.

## موتورها و منابع

<img src="banners/engines-banner.png" alt="Engines" width="100%">

</div>

<div dir="rtl" align="right">

| مولفه | نقش | لینک | مجوز |
|---|---|---|---|
| **Aether** (CluvexStudio) | هسته‌ی اصلی برای همه‌ی مسیرها | <https://github.com/CluvexStudio/Aether> | AGPL-3.0 |
| **sing-box** (libbox) | موتور پیش‌فرض TUN (با استک gVisor) | <https://github.com/SagerNet/sing-box> | GPL-3.0 با شروط اضافه |
| **Psiphon** (psiphon-tunnel-core) | مسیر عبور از فیلترینگ | <https://github.com/Psiphon-Labs/psiphon-tunnel-core> | GPL-3.0 |
| **Tor** | مسیر روتینگ پیازی | <https://www.torproject.org> | BSD-3-Clause |
| **Lyrebird** | پلاگین‌های ترنسپورت Tor (obfs4 و webtunnel) | <https://gitlab.torproject.org/tpo/anti-censorship/pluggable-transports/lyrebird> | BSD-3-Clause |
| **هسته‌ی Firefox VPN** (ClubWizard از clubapp8، با سرورهای Mozilla) | مسیر Firefox VPN | <https://github.com/clubapp8/ClubWizard> | GPL-3.0 |
| **warpcore** (همین مخزن، `warpcore/`) | مسیر WARP · MASQUE: SOCKS5 روی Cloudflare WARP (‏CONNECT-IP، ‏HTTP/3) | <https://github.com/quic-go/quic-go> | MIT |
| **Lantern** (radiance از Lantern) | مسیر Lantern | <https://github.com/getlantern/radiance> | GPL-3.0 |
| **OpenRung** (connectcore) | مسیر OpenRung | <https://github.com/openrung/openrung> | MPL-2.0 (connectcore) |
| **hev-socks5-tunnel** | موتور جایگزین TUN به SOCKS5 | <https://github.com/heiher/hev-socks5-tunnel> | MIT |

> مجوز دقیق و فعلی هر پروژه را در مخزن اصلی خودش بررسی کنید.

## نکته‌ها

- Firefox VPN یک کلاینت غیررسمی است. Firefox و Mozilla علامت تجاری Mozilla هستند و 8 VPN را Mozilla نساخته و تأیید نکرده است. فقط از اکانت‌هایی استفاده کنید که اجازه‌ی استفاده از آن‌ها را دارید و از شرایط Mozilla پیروی کنید.
- OpenRung و Lantern شبکه‌های شخص ثالث هستند و 8 VPN را پروژه‌های آن‌ها نساخته و تأیید نکرده‌اند. هر دو در این برنامه جدیدند و روی x86_64 در دسترس نیستند.
- Aether مجوز AGPL-3.0 دارد، پس این پروژه هم AGPL-3.0 است (فایل [LICENSE](LICENSE)).
- هسته‌ی Firefox VPN یعنی ClubWizard (GPL-3.0، <https://github.com/clubapp8/ClubWizard>) را workflow از مخزن خودش دانلود و بیلد می‌کند (از جمله اجراکننده‌ی اندروید `cmd/fxcore`)؛ هیچ بخشی از کد هسته در این مخزن نیست. در برنامه، در تنظیمات ← Firefox VPN و About از آن یاد شده است.
- سیاست علامت تجاری Aether از محصولات مشتق می‌خواهد نام و برند خودشان را داشته باشند؛ برای همین برنامه **8 VPN** نام دارد و از هسته فقط به‌عنوان منبع یاد می‌شود.
- فهرست مناطق Psiphon ثابت است و مجموعه‌ی واقعی به سرورهای Psiphon بستگی دارد.
- بریج‌های دلخواه Tor فقط obfs4 و webtunnel و بریج ساده را پشتیبانی می‌کنند؛ بقیه رد می‌شوند.
- با اشتراک‌گذاری پروکسی، هر کسی روی همان هات‌اسپات یا شبکه‌ی وای‌فای می‌تواند از آن استفاده کند. رمز هات‌اسپات را قوی بگذارید و بعد از کار اشتراک را خاموش کنید.

</div>
