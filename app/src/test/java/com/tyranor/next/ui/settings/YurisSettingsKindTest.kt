package com.tyranor.next.ui.settings

import com.tyranor.next.core.engine.EngineType
import org.junit.Assert.assertEquals
import org.junit.Test

class YurisSettingsKindTest {
    @Test
    fun yurisEngineHasItsOwnGlobalSettingsPage() {
        assertEquals(EngineSettingsKind.YURIS, engineSettingsKindOf(EngineType.YURIS))
    }

    @Test
    fun catSystemAndPcStayOnWinlator() {
        assertEquals(EngineSettingsKind.WINLATOR, engineSettingsKindOf(EngineType.CATSYSTEM2))
        assertEquals(EngineSettingsKind.WINLATOR, engineSettingsKindOf(EngineType.PC))
    }
}
