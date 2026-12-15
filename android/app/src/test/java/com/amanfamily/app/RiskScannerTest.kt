package com.amanfamily.app

import com.amanfamily.app.engine.RiskScanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RiskScannerTest {
    @Test fun findsSignsInEveryLanguage() {
        assertEquals(setOf(RiskScanner.GROOMING), RiskScanner.scan("ok but DON’T tell your parents, it's our little secret!!"))
        assertEquals(setOf(RiskScanner.GROOMING), RiskScanner.scan("ممكن ترسلي صورتك؟ وامسحي المحادثة بعدين"))
        assertEquals(setOf(RiskScanner.BULLYING), RiskScanner.scan("lol kys"))
        assertEquals(setOf(RiskScanner.SELF_HARM), RiskScanner.scan("Bazen ölmek istiyorum"))
        assertEquals(setOf(RiskScanner.SELF_HARM), RiskScanner.scan("je veux mourir"))
        assertEquals(setOf(RiskScanner.GROOMING), RiskScanner.scan("Не говори родителям"))
        assertEquals(setOf(RiskScanner.BULLYING, RiskScanner.SELF_HARM), RiskScanner.scan("todos te odian. quiero morir"))
        assertEquals(setOf(RiskScanner.SELF_HARM), RiskScanner.scan("أريد أن أموت"))
    }

    @Test fun ordinaryChatIsQuiet() {
        for (s in listOf("see you at school tomorrow", "this game is killing me haha", "skyscraper", "my mom said dinner is ready",
                "أرسل لي الواجب", "Annene selam söyle", "die Hausaufgaben", "")) {
            assertTrue(s, RiskScanner.scan(s).isEmpty())
        }
    }
}
