package com.apkuygulama.app

/**
 * Keskin nişancı modunda satın alınabilen tüfekler.
 *
 * power: zırhı delme gücü (1-5). Zırhlı hedefe gövdeden vurmak için power > zırh + 1 gerekir; kafa her zaman öldürür.
 * stability: nişan salınımının çarpanı (küçük = daha sabit). cycle: iki atış arası süre (sürgülü tüfekte
 * sürgü çekme süresi, yarı otomatikte kendiliğinden doldurma süresi). velocity: mermi hızı (m/s), yüksek olunca
 * mermi daha az düşer ve rüzgârdan daha az etkilenir. windRes: rüzgâr kaymasını ayrıca azaltır (0-1).
 */
class SniperRifle(
    val name: String,
    val kind: String,
    val desc: String,
    val price: Int,
    val power: Int,
    val maxZoom: Float,
    val stability: Float,
    val mag: Int,
    val cycle: Float,
    val semi: Boolean,
    val velocity: Float,
    val windRes: Float,
    val silenced: Boolean,
    val image: Int,
    val imgX: Float,
    val imgY: Float
)

object Rifles {
    val all = arrayOf(
        SniperRifle(
            "Av K-7", "Sürgülü av tüfeği", "Ahşap gövdeli, başlangıç tüfeği. Yakın ve orta mesafe için.",
            0, 2, 8f, 1.0f, 5, 0.7f, false, 800f, 0f, false, R.drawable.rifle_fp_0, 602f, 486.7f
        ),
        SniperRifle(
            "Kartal M24", "Sürgülü keskin nişancı tüfeği", "Dengeli ve isabetli. Dürbünü daha çok yaklaştırır.",
            1500, 3, 10f, 0.85f, 5, 0.6f, false, 850f, 0.1f, false, R.drawable.rifle_fp_1, 602f, 486.7f
        ),
        SniperRifle(
            "Şahin SR-25", "Yarı otomatik tüfek", "Sürgü çekmeye gerek yok, 10'luk şarjör. Hızlı ikinci atış.",
            3500, 3, 10f, 0.95f, 10, 0.35f, true, 830f, 0.1f, false, R.drawable.rifle_fp_2, 602f, 486.7f
        ),
        SniperRifle(
            "Bora .338", "Uzun menzil tüfeği", "Hızlı ve güçlü mermi: daha az düşer, zırhlı yeleği deler.",
            7000, 4, 14f, 0.75f, 5, 0.65f, false, 920f, 0.3f, false, R.drawable.rifle_fp_3, 602f, 482f
        ),
        SniperRifle(
            "Titan .50", "Ağır tüfek", "En güçlü mermi: her zırhı deler, rüzgârdan çok az etkilenir.",
            14000, 5, 16f, 0.85f, 5, 0.9f, false, 900f, 0.5f, false, R.drawable.rifle_fp_4, 602f, 480f
        ),
        SniperRifle(
            "Hayalet X", "Susturuculu yarı otomatik", "Sessiz: ıskalarsan kimse fark etmez. Çok sabit nişan.",
            22000, 4, 14f, 0.55f, 7, 0.4f, true, 900f, 0.3f, true, R.drawable.rifle_fp_5, 602f, 482f
        )
    )
}
