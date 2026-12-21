package com.awg31.proxy.model

/**
 * Парсер конфигураций WireGuard / AmneziaWG (1.x, 2.0, 3.0, 3.1) в формате .conf.
 * Поддерживает все поля профиля AWG 3.1:
 * - HeaderProtectionKey
 * - ContentPaddingAddition
 * - RandomTrailers
 * - DisableCookies
 * - Jc, Jmin, Jmax
 * - S1, S2, S3, S4
 * - H1, H2, H3, H4
 * - I1..I5
 */
data class AwgConfig(
    val interfaceSection: InterfaceSection,
    val peers: List<PeerSection>,
    val rawText: String
) {
    data class InterfaceSection(
        val privateKey: String = "",
        val address: List<String> = emptyList(),
        val dns: List<String> = emptyList(),
        val mtu: Int? = null,
        // AWG 1.x / 2.0 / 3.x обфускация
        val jc: Int? = null,
        val jmin: Int? = null,
        val jmax: Int? = null,
        val s1: Int? = null,
        val s2: Int? = null,
        val s3: Int? = null,
        val s4: Int? = null,
        val h1: String? = null,
        val h2: String? = null,
        val h3: String? = null,
        val h4: String? = null,
        val iPackets: Map<String, String> = emptyMap(), // I1..I5
        // AWG 3.1 специфичные параметры
        val headerProtectionKey: String? = null,
        val contentPaddingAddition: String? = null,
        val randomTrailers: String? = null,
        val disableCookies: String? = null,
        val extras: Map<String, String> = emptyMap()
    )

    data class PeerSection(
        val publicKey: String = "",
        val presharedKey: String? = null,
        val endpoint: String = "",
        val allowedIps: List<String> = emptyList(),
        val persistentKeepalive: Int? = null,
        val extras: Map<String, String> = emptyMap()
    )

    /** Определяет поколение протокола по наличию характерных полей. */
    fun detectProtocolVersion(): String {
        val iface = interfaceSection
        val has31Fields = !iface.headerProtectionKey.isNullOrBlank() ||
            !iface.contentPaddingAddition.isNullOrBlank() ||
            !iface.randomTrailers.isNullOrBlank() ||
            !iface.disableCookies.isNullOrBlank()
        if (has31Fields) return "AWG 3.1"

        val has20Fields = iface.s3 != null || iface.s4 != null || iface.iPackets.isNotEmpty() ||
            listOf(iface.h1, iface.h2, iface.h3, iface.h4).any { it?.contains("-") == true }
        if (has20Fields) return "AWG 2.0"

        val has1xFields = iface.jc != null || iface.s1 != null || iface.h1 != null
        if (has1xFields) return "AWG 1.x"

        return "WireGuard"
    }

    /** Валидирует обязательные поля конфигурации. */
    fun validate(): List<String> {
        val errors = mutableListOf<String>()
        if (interfaceSection.privateKey.isBlank()) {
            errors.add("Отсутствует PrivateKey в секции [Interface]")
        }
        if (interfaceSection.address.isEmpty()) {
            errors.add("Отсутствует Address в секции [Interface]")
        }
        if (peers.isEmpty()) {
            errors.add("Не найдена ни одна секция [Peer]")
        } else {
            peers.forEachIndexed { index, peer ->
                if (peer.publicKey.isBlank()) {
                    errors.add("Peer #${index + 1}: отсутствует PublicKey")
                }
                if (peer.endpoint.isBlank()) {
                    errors.add("Peer #${index + 1}: отсутствует Endpoint")
                } else if (!peer.endpoint.contains(":")) {
                    errors.add("Peer #${index + 1}: Endpoint должен быть в формате host:port")
                }
            }
        }
        if (!interfaceSection.disableCookies.isNullOrBlank()) {
            val v = interfaceSection.disableCookies.lowercase()
            if (v !in listOf("on", "off", "true", "false", "1", "0")) {
                errors.add("DisableCookies имеет некорректное значение: ${interfaceSection.disableCookies}")
            }
        }
        if (!interfaceSection.randomTrailers.isNullOrBlank()) {
            val v = interfaceSection.randomTrailers.lowercase()
            if (v !in listOf("on", "off", "true", "false", "1", "0")) {
                errors.add("RandomTrailers имеет некорректное значение: ${interfaceSection.randomTrailers}")
            }
        }
        return errors
    }

    fun toSummary(): String = buildString {
        appendLine("Профиль: ${detectProtocolVersion()}")
        appendLine("Address: ${interfaceSection.address.joinToString(", ").ifBlank { "—" }}")
        appendLine("DNS: ${interfaceSection.dns.joinToString(", ").ifBlank { "—" }}")
        interfaceSection.mtu?.let { appendLine("MTU: $it") }
        if (interfaceSection.jc != null || interfaceSection.jmin != null || interfaceSection.jmax != null) {
            appendLine("Junk: Jc=${interfaceSection.jc ?: "-"}, Jmin=${interfaceSection.jmin ?: "-"}, Jmax=${interfaceSection.jmax ?: "-"}")
        }
        if (listOf(interfaceSection.s1, interfaceSection.s2, interfaceSection.s3, interfaceSection.s4).any { it != null }) {
            appendLine("Padding: S1=${interfaceSection.s1 ?: "-"}, S2=${interfaceSection.s2 ?: "-"}, S3=${interfaceSection.s3 ?: "-"}, S4=${interfaceSection.s4 ?: "-"}")
        }
        if (listOf(interfaceSection.h1, interfaceSection.h2, interfaceSection.h3, interfaceSection.h4).any { !it.isNullOrBlank() }) {
            appendLine("Headers: H1=${interfaceSection.h1 ?: "-"}, H2=${interfaceSection.h2 ?: "-"}, H3=${interfaceSection.h3 ?: "-"}, H4=${interfaceSection.h4 ?: "-"}")
        }
        if (interfaceSection.iPackets.isNotEmpty()) {
            appendLine("Concealment: ${interfaceSection.iPackets.keys.sorted().joinToString(", ")}")
        }
        if (!interfaceSection.headerProtectionKey.isNullOrBlank()) {
            appendLine("HeaderProtectionKey: присутствует (${interfaceSection.headerProtectionKey.length} симв.)")
        }
        if (!interfaceSection.contentPaddingAddition.isNullOrBlank()) {
            appendLine("ContentPaddingAddition: ${interfaceSection.contentPaddingAddition}")
        }
        if (!interfaceSection.disableCookies.isNullOrBlank()) {
            appendLine("DisableCookies: ${interfaceSection.disableCookies}")
        }
        if (!interfaceSection.randomTrailers.isNullOrBlank()) {
            appendLine("RandomTrailers: ${interfaceSection.randomTrailers}")
        }
        peers.forEachIndexed { idx, p ->
            appendLine("Peer #${idx + 1}: ${p.endpoint} (AllowedIPs: ${p.allowedIps.joinToString(", ")})")
        }
    }.trim()

    companion object {
        fun parse(text: String): AwgConfig {
            var currentSection = ""
            val ifaceMap = mutableMapOf<String, String>()
            val peerMaps = mutableListOf<MutableMap<String, String>>()
            var currentPeer: MutableMap<String, String>? = null

            text.lineSequence().forEach { rawLine ->
                val line = rawLine
                    .substringBefore('#')
                    .substringBefore(';')
                    .trim()
                if (line.isEmpty()) return@forEach

                if (line.startsWith("[") && line.endsWith("]")) {
                    currentSection = line.substring(1, line.length - 1).trim().lowercase()
                    if (currentSection == "peer") {
                        val map = mutableMapOf<String, String>()
                        peerMaps.add(map)
                        currentPeer = map
                    }
                    return@forEach
                }

                val eq = line.indexOf('=')
                if (eq <= 0) return@forEach
                val key = line.substring(0, eq).trim()
                val value = line.substring(eq + 1).trim()

                when (currentSection) {
                    "interface" -> ifaceMap[key] = value
                    "peer" -> currentPeer?.set(key, value)
                }
            }

            val iPackets = mutableMapOf<String, String>()
            val ifaceExtras = mutableMapOf<String, String>()
            val knownIfaceKeys = setOf(
                "privatekey", "address", "dns", "mtu",
                "jc", "jmin", "jmax",
                "s1", "s2", "s3", "s4",
                "h1", "h2", "h3", "h4",
                "headerprotectionkey", "contentpaddingaddition",
                "randomtrailers", "disablecookies"
            )
            ifaceMap.forEach { (k, v) ->
                val kl = k.lowercase()
                if (Regex("^i[1-5]$").matches(kl)) {
                    iPackets[k.uppercase()] = v
                } else if (kl !in knownIfaceKeys) {
                    ifaceExtras[k] = v
                }
            }

            fun mapGet(m: Map<String, String>, name: String): String? =
                m.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

            fun splitCsv(value: String?): List<String> =
                value?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() } ?: emptyList()

            val iface = InterfaceSection(
                privateKey = mapGet(ifaceMap, "PrivateKey").orEmpty(),
                address = splitCsv(mapGet(ifaceMap, "Address")),
                dns = splitCsv(mapGet(ifaceMap, "DNS")),
                mtu = mapGet(ifaceMap, "MTU")?.toIntOrNull(),
                jc = mapGet(ifaceMap, "Jc")?.toIntOrNull(),
                jmin = mapGet(ifaceMap, "Jmin")?.toIntOrNull(),
                jmax = mapGet(ifaceMap, "Jmax")?.toIntOrNull(),
                s1 = mapGet(ifaceMap, "S1")?.toIntOrNull(),
                s2 = mapGet(ifaceMap, "S2")?.toIntOrNull(),
                s3 = mapGet(ifaceMap, "S3")?.toIntOrNull(),
                s4 = mapGet(ifaceMap, "S4")?.toIntOrNull(),
                h1 = mapGet(ifaceMap, "H1"),
                h2 = mapGet(ifaceMap, "H2"),
                h3 = mapGet(ifaceMap, "H3"),
                h4 = mapGet(ifaceMap, "H4"),
                iPackets = iPackets,
                headerProtectionKey = mapGet(ifaceMap, "HeaderProtectionKey"),
                contentPaddingAddition = mapGet(ifaceMap, "ContentPaddingAddition"),
                randomTrailers = mapGet(ifaceMap, "RandomTrailers"),
                disableCookies = mapGet(ifaceMap, "DisableCookies"),
                extras = ifaceExtras
            )

            val knownPeerKeys = setOf("publickey", "presharedkey", "endpoint", "allowedips", "persistentkeepalive")
            val peers = peerMaps.map { pm ->
                val extras = pm.filterKeys { it.lowercase() !in knownPeerKeys }
                PeerSection(
                    publicKey = mapGet(pm, "PublicKey").orEmpty(),
                    presharedKey = mapGet(pm, "PresharedKey"),
                    endpoint = mapGet(pm, "Endpoint").orEmpty(),
                    allowedIps = splitCsv(mapGet(pm, "AllowedIPs")),
                    persistentKeepalive = mapGet(pm, "PersistentKeepalive")?.toIntOrNull(),
                    extras = extras
                )
            }

            return AwgConfig(
                interfaceSection = iface,
                peers = peers,
                rawText = text
            )
        }
    }
}
