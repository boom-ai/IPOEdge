package com.boomai.ipoedge.data.allotment

/** All registrar clients, keyed by the CONTRACT RegistrarCode string. */
object RegistrarRegistry {
    private val clients: List<RegistrarClient> = listOf(
        KfintechClient(),
        MufgClient(),
        BigshareClient(),
        CameoClient(),
        SkylineClient(),
        PurvaClient(),
        MaashitlaClient(),
        IntegratedClient(),
        AlankitClient(),
        WebOnlyClient("BEETAL", "https://beetal.in/investor-services/"),
        WebOnlyClient("MAHESHWARI", "https://www.mdpl.in/"),
        WebOnlyClient("CIL", "https://www.cilsecurities.com/")
    )

    fun all(): List<RegistrarClient> = clients

    fun get(code: String?): RegistrarClient? {
        val c = canonicalCode(code) ?: return null
        return clients.firstOrNull { it.code == c }
    }

    /** Accepts CONTRACT codes plus common spellings ("LINKINTIME", "KFIN", "Link Intime India Pvt Ltd" ...). */
    fun canonicalCode(raw: String?): String? {
        val t = raw?.trim()?.uppercase()?.replace(Regex("[^A-Z0-9]+"), "") ?: return null
        if (t.isEmpty()) return null
        return when {
            t.startsWith("KFIN") || t.startsWith("KARVY") -> "KFINTECH"
            t.startsWith("MUFG") || t.startsWith("LINKINTIME") -> "MUFG"
            t.startsWith("BIGSHARE") -> "BIGSHARE"
            t.startsWith("CAMEO") -> "CAMEO"
            t.startsWith("SKYLINE") -> "SKYLINE"
            t.startsWith("PURVA") -> "PURVA"
            t.startsWith("MAASHITLA") -> "MAASHITLA"
            t.startsWith("INTEGRATED") -> "INTEGRATED"
            t.startsWith("BEETAL") -> "BEETAL"
            t.startsWith("ALANKIT") -> "ALANKIT"
            t.startsWith("MAHESHWARI") -> "MAHESHWARI"
            t.startsWith("CIL") -> "CIL"
            else -> null
        }
    }
}
