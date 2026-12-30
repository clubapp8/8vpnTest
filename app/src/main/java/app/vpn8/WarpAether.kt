package app.vpn8

/**
 * The WARP · MASQUE tab can run on Aether, the engine ZedSecure uses for its MASQUE profiles. The tab's options
 * become the same command line ZedSecure builds: MASQUE protocol, base server name www.chess.com, TLS
 * fingerprint presets, ECH, ClientHello fragmentation and the scan mode.
 */
object WarpAether {
    /** The base server name ZedSecure sends when none is set. */
    const val BASE_SNI = "www.chess.com"
    const val ECH_DNS = "udp://1.1.1.1"
    const val ECH_DOMAIN = "cloudflare-ech.com"

    /** Aether settings for the WARP tab: the user's general settings, with the WARP tab's choices laid over them. */
    fun settings(s: Settings, port: Int): Settings {
        val h2 = WarpStore.transport.value != "h3" // "auto" means HTTP/2 here: QUIC is blocked on many networks
        val typed = WarpStore.sni.value.trim()
        val names = Sni.names(typed)
        val (mode, list) = when {
            typed.equals("auto", ignoreCase = true) -> "auto" to s.sniList
            names.isNotEmpty() -> "custom" to names.joinToString(",")
            else -> "custom" to BASE_SNI // empty or "base": what ZedSecure sends
        }
        val scan = WarpStore.scan.value.takeIf { it in AETHER_SCANS } ?: "balanced"
        val ep = WarpStore.endpoint.value.takeIf { it.isNotEmpty() && WarpStore.endpointOk(it) } ?: ""
        val extra = (listOf(s.extraArgs.trim()) + flags(h2)).filter { it.isNotEmpty() }.joinToString(" ")
        return s.copy(
            route = Route.AETHER, protocol = Protocol.MASQUE, aetherVersion = WarpStore.aetherVersion.value,
            carrier = if (h2) "h2" else "h3", scan = scan,
            sniMode = mode, sniList = list, endpoint = ep, ipVersion = WarpStore.ipVersion.value,
            socksPort = port, socksShare = false, httpEnabled = false, httpShare = false,
            extraArgs = extra
        )
    }

    private val AETHER_SCANS = setOf("turbo", "balanced", "thorough", "verified", "ironclad")

    /** Flags ZedSecure adds for a MASQUE profile, quoted for the extra-arguments line. */
    private fun flags(h2: Boolean): List<String> {
        val a = ArrayList<String>()
        if (h2 && WarpStore.fragment.value) a += "--fragment"
        if (WarpStore.ech.value) a += listOf("--ech", "auto", "--ech-dns", ECH_DNS, "--ech-domain", ECH_DOMAIN)
        a += Fingerprint.of(WarpStore.fingerprint.value).arguments
        // Only 2.5.0 knows --opener: 2.8.8 stops with "unknown option".
        if (!h2 && WarpStore.aetherVersion.value == AETHER_V250 && WarpStore.opener.value in setOf("stun", "quic-v2")) a += listOf("--opener", WarpStore.opener.value)
        return a.map { if (it.any { c -> c.isWhitespace() || c == '"' }) "\"$it\"" else it }
    }

    private const val CHROME_SIGALGS = "ecdsa_secp256r1_sha256:rsa_pss_rsae_sha256:rsa_pkcs1_sha256:" +
        "ecdsa_secp384r1_sha384:rsa_pss_rsae_sha384:rsa_pkcs1_sha384:rsa_pss_rsae_sha512:rsa_pkcs1_sha512"

    private const val CHROME_TRUST_ANCHORS = "44947.2.1:44947.2.6:44947.2.13:44947.2.14:44947.2.15:44947.2.18:44947.2.19:" +
        "44947.2.20:52580.200109.1.7:52580.200109.1.8:52580.200109.1.9:52580.200109.1.10:52580.200109.1.11:" +
        "52580.200109.1.12:52580.200109.1.13:52580.200109.1.18:52580.200109.1.19:11129.9.1:11129.9.4:11129.9.5:" +
        "11129.9.6:11129.9.7:11129.9.8:11129.9.10:11129.9.11:11129.9.12:11129.9.13:11129.9.15"

    /** TLS ClientHello presets of the MASQUE carrier, the same values ZedSecure passes to Aether. */
    enum class Fingerprint(
        val id: String,
        private val ciphers: String,
        private val grease: Boolean,
        private val groups: String,
        private val sigalgs: String,
        private val tls13Ciphers: String? = null,
        private val keyShares: String? = null,
        private val greaseSigalgs: Boolean = false,
        private val certCompression: String? = null,
        private val alps: String? = null,
        private val trustAnchors: String? = null,
        private val serverPadding: Int? = null,
        private val echGrease: Boolean = false,
        private val ocspStapling: Boolean = true,
        private val sct: Boolean = true,
        private val sessionTicket: Boolean = true,
        private val permuteExtensions: Boolean = true,
    ) {
        CHROME(
            "chrome", "ALL:!aPSK:!ECDSA+SHA1:!3DES", true, "X25519MLKEM768:X25519:P-256:P-384",
            sigalgs = "mldsa44:mldsa65:mldsa87:$CHROME_SIGALGS", greaseSigalgs = true, certCompression = "brotli",
            alps = "new", trustAnchors = CHROME_TRUST_ANCHORS, serverPadding = 6000, echGrease = true
        ),
        CHROME_120(
            "chrome-120", "ALL:!aPSK:!ECDSA+SHA1:!3DES", true, "X25519:P-256:P-384",
            sigalgs = CHROME_SIGALGS, certCompression = "brotli", alps = "old", echGrease = true
        ),
        FIREFOX(
            "firefox",
            "ECDHE-ECDSA-AES128-GCM-SHA256:ECDHE-RSA-AES128-GCM-SHA256:ECDHE-ECDSA-CHACHA20-POLY1305:ECDHE-RSA-CHACHA20-POLY1305:" +
                "ECDHE-ECDSA-AES256-GCM-SHA384:ECDHE-RSA-AES256-GCM-SHA384:ECDHE-RSA-AES128-SHA:ECDHE-RSA-AES256-SHA:" +
                "AES128-GCM-SHA256:AES256-GCM-SHA384:AES128-SHA:AES256-SHA",
            false, "X25519MLKEM768:X25519:P-256:P-384:P-521",
            sigalgs = "ecdsa_secp256r1_sha256:ecdsa_secp384r1_sha384:ecdsa_secp521r1_sha512:rsa_pss_rsae_sha256:" +
                "rsa_pss_rsae_sha384:rsa_pss_rsae_sha512:rsa_pkcs1_sha256:rsa_pkcs1_sha384:rsa_pkcs1_sha512:ecdsa_sha1:" +
                "rsa_pkcs1_sha1",
            tls13Ciphers = "TLS_AES_128_GCM_SHA256:TLS_CHACHA20_POLY1305_SHA256:TLS_AES_256_GCM_SHA384",
            keyShares = "X25519MLKEM768:X25519:P-256", certCompression = "zlib:brotli:zstd", echGrease = true,
            sessionTicket = false, permuteExtensions = false
        ),
        SEMI_PYTHON(
            "semi-python",
            "ECDHE-ECDSA-AES256-GCM-SHA384:ECDHE-RSA-AES256-GCM-SHA384:ECDHE-ECDSA-AES128-GCM-SHA256:ECDHE-RSA-AES128-GCM-SHA256:" +
                "ECDHE-ECDSA-CHACHA20-POLY1305:ECDHE-RSA-CHACHA20-POLY1305:ECDHE-ECDSA-AES256-SHA:ECDHE-RSA-AES256-SHA:" +
                "ECDHE-ECDSA-AES128-SHA256:ECDHE-RSA-AES128-SHA256",
            false, "X25519MLKEM768:X25519:P-256:P-384:P-521",
            sigalgs = "mldsa65:mldsa87:mldsa44:ecdsa_secp256r1_sha256:ecdsa_secp384r1_sha384:ecdsa_secp521r1_sha512:" +
                "ed25519:rsa_pss_rsae_sha256:rsa_pss_rsae_sha384:rsa_pss_rsae_sha512:rsa_pkcs1_sha256:rsa_pkcs1_sha384:" +
                "rsa_pkcs1_sha512",
            tls13Ciphers = "TLS_AES_256_GCM_SHA384:TLS_CHACHA20_POLY1305_SHA256:TLS_AES_128_GCM_SHA256",
            ocspStapling = false, sct = false, permuteExtensions = false
        ),
        GO(
            "go",
            "ECDHE-ECDSA-AES128-GCM-SHA256:ECDHE-RSA-AES128-GCM-SHA256:ECDHE-ECDSA-AES256-GCM-SHA384:ECDHE-RSA-AES256-GCM-SHA384:" +
                "ECDHE-ECDSA-CHACHA20-POLY1305:ECDHE-RSA-CHACHA20-POLY1305:ECDHE-ECDSA-AES128-SHA:ECDHE-RSA-AES128-SHA:" +
                "ECDHE-ECDSA-AES256-SHA:ECDHE-RSA-AES256-SHA",
            false, "X25519MLKEM768:X25519:P-256:P-384:P-521",
            sigalgs = "mldsa44:mldsa65:mldsa87:rsa_pss_rsae_sha256:ecdsa_secp256r1_sha256:ed25519:rsa_pss_rsae_sha384:" +
                "rsa_pss_rsae_sha512:rsa_pkcs1_sha256:rsa_pkcs1_sha384:rsa_pkcs1_sha512:ecdsa_secp384r1_sha384:" +
                "ecdsa_secp521r1_sha512",
            sessionTicket = false, permuteExtensions = false
        );

        val arguments: List<String>
            get() = buildList {
                addAll(listOf("--tls-ciphers", ciphers))
                tls13Ciphers?.let { addAll(listOf("--tls13-ciphers", it)) }
                addAll(listOf("--tls-groups", groups))
                keyShares?.let { addAll(listOf("--tls-key-shares", it)) }
                addAll(listOf("--tls-sigalgs", sigalgs))
                certCompression?.let { addAll(listOf("--tls-cert-compression", it)) }
                alps?.let { addAll(listOf("--tls-alps", it)) }
                trustAnchors?.let { addAll(listOf("--tls-trust-anchors", it)) }
                serverPadding?.let { addAll(listOf("--tls-server-padding", it.toString())) }
                if (!grease) add("--disable-grease")
                if (greaseSigalgs) add("--enable-grease-sigalgs")
                if (echGrease) add("--enable-ech-grease")
                if (!ocspStapling) add("--disable-ocsp-stapling")
                if (!sct) add("--disable-sct")
                if (!sessionTicket) add("--disable-session-ticket")
                if (!permuteExtensions) add("--disable-extension-permutation")
            }

        companion object {
            /** An unknown name (safari, ios and edge belong to the Go core only) falls back to Chrome. */
            fun of(id: String?): Fingerprint = values().firstOrNull { it.id == id } ?: CHROME
        }
    }
}
