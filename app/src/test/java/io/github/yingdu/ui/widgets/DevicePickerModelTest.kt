package io.github.yingdu.ui.widgets

import io.github.yingdu.api.PairedDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class DevicePickerModelTest {

    @Test
    fun pinsRecommendedClassicGlassesAndWarnsBleEntries() {
        val devices = listOf(
            PairedDevice(
                address = "AA:BB:CC:DD:EE:01",
                name = "Nimo_G2_BLE",
                likelyNimo = false,
                remembered = true,
            ),
            PairedDevice(
                address = "AA:BB:CC:DD:EE:02",
                name = "Speaker AB:CD:11:22:33:44",
                likelyNimo = false,
                remembered = false,
            ),
            PairedDevice(
                address = "AA:BB:CC:DD:EE:03",
                name = "Nimo Air",
                likelyNimo = true,
                remembered = false,
            ),
            PairedDevice(
                address = "AA:BB:CC:DD:EE:04",
                name = "Nimo Glasses 11:22:33:44:55:66",
                likelyNimo = true,
                remembered = true,
            ),
        )

        val entries = DevicePickerModel.classify(devices)
        assertEquals(4, entries.size)

        // 1. 置顶上次使用的推荐经典蓝牙眼镜，且剥离 MAC
        assertEquals(DeviceCategory.RECOMMENDED_CLASSIC, entries[0].category)
        assertEquals("Nimo Glasses", entries[0].displayName)
        assertEquals("经典蓝牙", entries[0].tagText)
        assertFalse(entries[0].displayName.contains("11:22"))

        // 2. 其余推荐经典蓝牙眼镜紧随其后
        assertEquals(DeviceCategory.RECOMMENDED_CLASSIC, entries[1].category)
        assertEquals("Nimo Air", entries[1].displayName)

        // 3. 其他经典蓝牙设备居中且剥离 MAC
        assertEquals(DeviceCategory.OTHER_CLASSIC, entries[2].category)
        assertEquals("Speaker", entries[2].displayName)
        assertEquals("请确认", entries[2].tagText)

        // 4. _BLE 条目沉底并明确标示避开
        assertEquals(DeviceCategory.AVOID_BLE, entries[3].category)
        assertEquals("Nimo_G2_BLE", entries[3].displayName)
        assertEquals("避开", entries[3].tagText)
    }
}
