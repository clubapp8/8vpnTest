<div align="center">

<img src="banners/github-banner-en.png" alt="8 VPN" width="100%">

**[English](README.md) · [فارسی](README.fa.md) · [日本語](#japanese)**

[![Latest release](https://img.shields.io/github/v/release/clubapp8/8vpn?label=latest%20release&logo=github)](https://github.com/clubapp8/8vpn/releases/latest)
[![Telegram](https://img.shields.io/badge/Telegram-@Clubapp8-26A5E4?logo=telegram&logoColor=white)](https://t.me/Clubapp8)
[![License](https://img.shields.io/badge/license-AGPL--3.0-blue)](LICENSE)
![Version](https://img.shields.io/badge/version-8.11-brightgreen)
![Platform](https://img.shields.io/badge/platform-Android%208%2B-3DDC84?logo=android&logoColor=white)
![UI](https://img.shields.io/badge/UI-Jetpack%20Compose-4285F4?logo=jetpackcompose&logoColor=white)

</div>

---

<a id="japanese"></a>

# 8 VPN — 日本語

**Aether** コアをベースに、**Psiphon**、**Tor**、**Firefox VPN**、**OpenRung**、**Lantern**、**WARP** を利用できる軽量な Android 向け VPN クライアントです。デフォルトの TUN エンジンには **sing-box**（libbox）を、フォールバックには **hev-socks5-tunnel** を使用しています。
Jetpack Compose と Material 3 で作られており、デフォルトはダークテーマで、英語とペルシア語（RTL）に対応しています。

📢 Telegram チャンネル：<https://t.me/Clubapp8>

## 最新リリース

⬇️ **[最新バージョンをダウンロード](https://github.com/clubapp8/8vpn/releases/latest)**：GitHub の最新リリースが開きます。APK ファイルは *Assets* にあります。

## 機能

- **Firefox VPN**（8.8 の新機能）：Aether、Psiphon、Tor に続く4つ目のコア。ご自身の無料の Firefox アカウントでサインインします（アカウントの作成用に、アプリは <https://accounts.mozilla.org>、<https://accounts.firefox.com>、および一時メールの <https://boomlify.com> へのリンクを表示します）。サーバーは自動、高速、または選んだ国から選択できます。単独で動作（**Firefox**）するほか、Aether の背後でも動作します（**Aether → Firefox**：Mozilla へは Aether 経由で接続され、その際は HTTP/2 が使われます）。サーバーの選択肢（自動 / 高速 / 国指定）は同じです。
  - **ブラウザでサインイン**：サインインフォームが拒否された場合（Mozilla のセキュリティチェック、ブロックされたネットワーク、Google/Apple アカウントなど）、アプリ内で Mozilla 自身のサインインページを開けます。フォームの下のボタンからいつでも開けます。パスワードがアプリに渡ることはありません。
  - **アカウント管理**：順序（上/下）、アカウントごとのオン/オフ、データの更新、接続中の「今すぐ使う」、次のアカウントに切り替わるデータ使用率（％）。
  - **日別使用量チャート**：アカウントごと（またはすべて合計、7日または30日）。各アカウントの残りデータから算出します。シンプルな Canvas に描画した明るい色の棒グラフです。
  - **データ残量アラート**：アカウントが設定した割合（デフォルトは 90%）を超えたときと、アクティブなアカウントが切り替わったときに通知します。常駐通知にも残りデータが表示されます。
  - **アカウントのバックアップと復元**：デバイス間で移行できます。システムのファイルピッカーで保存し、自分で決めたパスワードでロックされます（AES-256-GCM）。
- **WARP · MASQUE**（Clubflare の代わり）：5つ目のコア `warpcore`（ソースは `warpcore/`）。MASQUE（HTTP/3 上の CONNECT-IP）で Cloudflare WARP に接続する独立した Go 製コアです。ホーム画面で **WARP デバイスを登録** を一度タップすると、端末に保存されます。ゲートウェイ `IP:port` と TLS サーバー名は任意です。**TCP のみ**で SOCKS5 のみ（HTTP プロキシなし）。新しく、実機では未テストです。
- **Lantern**：サーバーは自動またはロケーション指定、全トンネルまたはスマートルーティング、広告ブロック、Lantern アカウント（メールとパスワード）でのサインインに対応。使用量と総量をバーで表示し、データを使い切ると通知します（別ルートへの自動切り替えは任意）。新機能のため、問題があればご報告ください。x86_64 では利用できません。
- **OpenRung**：自動接続、または国やリレーを選択できます。カスタムブローカー、IPv4 優先、一覧の更新間隔を設定可能。単独でも Aether の後段（**Aether → OpenRung**）でも動作します。新機能のため、問題があればご報告ください。x86_64 では利用できません。
- **2つのモード**：VPN（デバイス全体の通信がトンネルを通ります）またはプロキシのみ（ローカルの SOCKS5 と、オプションの HTTP プロキシ）。VPN / プロキシの切り替えとルートの切り替えは **Settings** にあるため、ホーム画面はすっきりしたままです。
- **ホーム画面のコアタブ**：1段目は Aether、Aether 2、Psiphon、Tor、2段目は Firefox、OpenRung、Lantern、WARP です。コアを切り替えるには一度切断してください。
- **OpenRung と Lantern のロケーション選択**：接続ボタンの下のボタンから、国ごとにまとめられた検索可能な一覧を開きます。初期設定は自動選択です。OpenRung では個別のリレーと最近の選択も表示されます。
- **ルートの切り替え**：Aether、Aether → Psiphon、Aether → Tor、Psiphon のみ、Tor のみ、および逆方向のルート（Psiphon → MASQUE、Tor → MASQUE）。さらに Aether → Firefox、Aether → OpenRung、そして Firefox、OpenRung、Lantern、WARP の単独利用も可能です。
  Aether のプロトコル：MASQUE、WireGuard、WARP-in-MASQUE（Gool）、WARP-in-WARP（Gool classic）、MASQUE-in-MASQUE。Psiphon ではリージョンとモードを選択でき、Tor には **カスタムブリッジ** を含むブリッジのオプションがあります（obfs4 と webtunnel の行を固定サイズのスクロール可能なボックスに入力でき、Telegram ボット @GetBridgesBot からブリッジを取得して貼り付けるボタンもあります）。
- **スマート再接続**：コアが停止したとき、ping が失敗したとき、またはネットワークが切り替わったとき（Wi-Fi ↔ モバイルデータ）に再接続します。ゲートウェイを新たにスキャンして再試行するか、最後に動作したゲートウェイにすばやく戻ります。
- **カスタムエンドポイント**：独自のゲートウェイ `IP:port`（外側と内側のホップ）を設定して、スキャンをスキップできます。
- **プロキシをほかのデバイスと共有**：ホットスポットや USB テザリング経由で、ノートパソコンや別のスマートフォンから SOCKS5 / HTTP プロキシを使えるようにします。*Share SOCKS5 and HTTP* セクションには、接続できるすべてのアドレスが1つのボックスに一覧表示され（タップでコピー）、このスマートフォンでの HTTP とほかのデバイス向けの HTTP をそれぞれ別のスイッチで切り替えられます。
- **すべてを1つのアドレスで**：*Share everything on one address* を使うと、SOCKS5 と HTTP を1つのポート（デフォルトは `1830`）で提供し、常に接続中のモードの **最終出力** を流します。**OpenRung** と **Lantern** のプロキシはこのスマートフォン内でのみ待ち受けるため、他のデバイスと共有する場合はこの機能を使ってください。
- **スプリットトンネリング**：選択したアプリだけを含める、または除外できます。
- **ルーティングルール**：ブロックリストとダイレクトリスト（ドメイン、IP、CIDR、ポート）、トンネル内のカスタム DNS、上流プロキシ（`socks5://` または `http://`）。
- **一時停止と再開**：Stop ボタンはコアを動かしたまま VPN だけをオフにするため、Start ですぐに再開できます。
- **チューニング**：スキャンレベル、難読化プロファイル、IP バージョン、パフォーマンスプロファイル、TUN MTU、TCP バッファ、ping の間隔と失敗回数、接続の試行回数と遅延、Aether の追加引数。
- **ライブ情報**：ping、ダウンロード/アップロード速度、リンク速度、国旗付きの出口 IP、最後に切断された理由、コピーや共有ができるログ。
- **アップデートの確認**：About 画面から GitHub の最新リリースを確認します。自動で何かをダウンロードしたりインストールしたりすることはありません。
- **折りたたみ式の設定**：General、Split tunneling、Core and protocol、Routing、Psiphon、Tor、Share SOCKS5 and HTTP、Advanced、Clear cache がそれぞれ独立したセクションになっており、Settings の上部にログボタンがあります。
- **ホーム画面ウィジェット**（接続 / 切断、残りデータ、7日間のミニチャート）と、アプリアイコンの**長押しショートカット**（接続 / 切断）。
- クイック設定タイル（ステータスバーから VPN を切り替え）、起動時の自動開始、バッテリー最適化へのショートカット、ダイナミックカラー（Android 12 以降）、ダーク / ライトテーマ。
- 完全な RTL サポートを備えた英語とペルシア語の UI。

## スクリーンショット

<p align="center">
  <img src="screenshots/01-home.jpg" width="180" alt="ホーム画面（接続中）">
  <img src="screenshots/02-settings.jpg" width="180" alt="設定のセクション">
  <img src="screenshots/03-share.jpg" width="180" alt="SOCKS5 と HTTP の共有">
  <img src="screenshots/04-light-theme.jpg" width="180" alt="ライトテーマ">
  <img src="screenshots/05-about.jpg" width="180" alt="About">
</p>

## 仕組み

```
VPN mode:    apps -> VpnService (TUN) -> sing-box (gVisor stack) -> SOCKS5 127.0.0.1:1819 -> Aether / Psiphon / Tor / OpenRung / Lantern -> internet
Proxy-only:  apps -> SOCKS5 127.0.0.1:1819 (or HTTP 127.0.0.1:1822) -> Aether / Psiphon / Tor / OpenRung / Lantern -> internet
```

ポート：SOCKS5 は `1819`（変更可能）、Tor は `1820`、Psiphon は `1821`、オプションの HTTP は `1822`（変更可能）、共有の単一アドレスは `1830`（変更可能、デフォルトでは `0.0.0.0` で待ち受け）です。OpenRung と Lantern は、SOCKS5 ポート上で SOCKS5 と HTTP の両方を `127.0.0.1` のみに提供します。Aether → OpenRung では、Aether が内部で `1823` を使用します。

**TUN エンジン**（Settings → VPN engine）：

- **sing-box**（デフォルト）：DNS には sing-box が応答します（プロキシ経由の DNS over TCP）。Psiphon と Tor では DNS 以外の UDP をすぐに拒否するため、アプリは QUIC から TCP にフォールバックします。
- **hev-socks5-tunnel**：軽量な代替エンジンです。sing-box ライブラリが見つからない場合や起動に失敗した場合、アプリは自動的にこちらにフォールバックします。

## エンジンとクレジット

<img src="banners/engines-banner.png" alt="エンジン" width="100%">

| コンポーネント | 役割 | リンク | ライセンス |
|---|---|---|---|
| **Aether** (CluvexStudio) | すべてのルートで使われるコアエンジン | <https://github.com/CluvexStudio/Aether> | AGPL-3.0 |
| **sing-box** (libbox) | デフォルトの TUN エンジン（gVisor スタック） | <https://github.com/SagerNet/sing-box> | GPL-3.0（追加条項あり） |
| **Psiphon** (psiphon-tunnel-core) | 検閲回避ルート | <https://github.com/Psiphon-Labs/psiphon-tunnel-core> | GPL-3.0 |
| **Tor** | オニオンルーティングのルート | <https://www.torproject.org> | BSD-3-Clause |
| **Lyrebird** | Tor のプラガブルトランスポート（obfs4、webtunnel） | <https://gitlab.torproject.org/tpo/anti-censorship/pluggable-transports/lyrebird> | BSD-3-Clause |
| **Firefox VPN core** (clubapp8 の ClubWizard、Mozilla のサーバーを使用) | Firefox VPN ルート | <https://github.com/clubapp8/ClubWizard> | GPL-3.0 |
| **warpcore**（このリポジトリ、`warpcore/`） | WARP · MASQUE ルート：Cloudflare WARP 上の SOCKS5（CONNECT-IP、HTTP/3） | <https://github.com/quic-go/quic-go> | MIT |
| **Lantern**（Lantern の radiance） | Lantern ルート | <https://github.com/getlantern/radiance> | GPL-3.0 |
| **OpenRung**（connectcore） | OpenRung ルート | <https://github.com/openrung/openrung> | MPL-2.0（connectcore） |
| **hev-socks5-tunnel** | フォールバック用の TUN → SOCKS5 エンジン | <https://github.com/heiher/hev-socks5-tunnel> | MIT |

> 最新のライセンス条件は、各上流リポジトリで確認してください。

## 注意事項

- Firefox VPN は非公式のクライアントです。Firefox と Mozilla は Mozilla の商標であり、8 VPN は Mozilla が作成または承認したものではありません。利用が許可されているアカウントのみを使用し、Mozilla の利用規約に従ってください。
- OpenRung と Lantern は第三者のネットワークであり、8 VPN は各プロジェクトが作成または承認したものではありません。どちらも本アプリでは新機能で、x86_64 では利用できません。
- Aether は AGPL-3.0 のため、このプロジェクトも AGPL-3.0 です（[LICENSE](LICENSE) を参照）。
- Firefox VPN コア（clubapp8 の ClubWizard、GPL-3.0、<https://github.com/clubapp8/ClubWizard>）は、ワークフローが専用リポジトリからダウンロードしてビルドします（Android 用ランナー `cmd/fxcore` も含む）。このリポジトリにはコアのコードは含まれません。アプリ内では Settings → Firefox VPN と About にクレジットを表記しています。
- Aether の商標ポリシーでは、派生製品に独自の名前とブランドを使うよう求めているため、アプリの名前は **8 VPN** とし、コアはクレジットとしてのみ記載しています。
- Psiphon のリージョン一覧は静的なもので、実際に利用できるリージョンは Psiphon のサーバーによって異なります。
- カスタムの Tor ブリッジは obfs4、webtunnel、プレーンブリッジのみに対応しており、それ以外のトランスポートはスキップされます。
- プロキシを共有すると、同じホットスポットや Wi-Fi ネットワーク上の誰でもそれを利用できます。ホットスポットには強力なパスワードを設定し、使い終わったら共有をオフにしてください。
