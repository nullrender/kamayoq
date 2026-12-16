package app.kamayoq.core.downloads

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class DownloadPolicyTest {

    @Test
    fun `dado o padrão de baixar só no Wi-Fi, então começa desligado`() {
        assertFalse(DownloadPolicy.DEFAULT_WIFI_ONLY)
    }

    @Test
    fun `dado baixar só no Wi-Fi desligado, quando verifico em rede sem medição, medida ou sem rede, então permite`() {
        assertEquals(DownloadDecision.ALLOW, DownloadPolicy.check(wifiOnly = false, DownloadNetwork.UNMETERED))
        assertEquals(DownloadDecision.ALLOW, DownloadPolicy.check(wifiOnly = false, DownloadNetwork.METERED))
        assertEquals(DownloadDecision.ALLOW, DownloadPolicy.check(wifiOnly = false, DownloadNetwork.OFFLINE))
    }

    @Test
    fun `dado baixar só no Wi-Fi ligado e rede sem medição, quando verifico se pode baixar, então permite`() {
        assertEquals(DownloadDecision.ALLOW, DownloadPolicy.check(wifiOnly = true, DownloadNetwork.UNMETERED))
    }

    @Test
    fun `dado baixar só no Wi-Fi ligado e rede medida, quando verifico se pode baixar, então impede pedindo Wi-Fi`() {
        assertEquals(DownloadDecision.WIFI_REQUIRED, DownloadPolicy.check(wifiOnly = true, DownloadNetwork.METERED))
    }

    @Test
    fun `dado baixar só no Wi-Fi ligado e sem rede ativa, quando verifico se pode baixar, então impede pedindo Wi-Fi`() {
        assertEquals(DownloadDecision.WIFI_REQUIRED, DownloadPolicy.check(wifiOnly = true, DownloadNetwork.OFFLINE))
    }
}
