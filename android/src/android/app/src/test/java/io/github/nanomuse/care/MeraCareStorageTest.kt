package io.github.nanomuse.care

import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * JVM tests for the private-file storage in MeraCare.kt and for real files driven by the care
 * engine. They use only java.io and java.time, so they run in the plain unit test task without
 * an Android Context.
 */
class MeraCareStorageTest {
    @get:Rule val temp = TemporaryFolder()

    private fun careFile(root: File = temp.root): File = File(root, "$CARE_DIRECTORY/$CARE_FILE")

    private fun staged(file: File): File = File(file.parentFile, file.name + ".tmp")

    private fun backup(file: File): File = File(file.parentFile, file.name + ".corrupt")

    @Test fun `a fresh install has no record and reading does not create a folder`() {
        val file = careFile()
        val storage = FileCareStorage(file)
        assertNull(storage.read())
        assertFalse(file.exists())
        assertFalse(file.parentFile!!.exists())
        assertNull(FileCareStorage(File(temp.newFolder(), "missing/care-state.txt")).read())
    }

    @Test fun `write creates the care folder and read returns exactly the stored UTF-8 text`() {
        val file = careFile()
        val storage = FileCareStorage(file)
        val text = "mera-care/1\nday=2026-12-19\ncoins=10\npetted=true\nend\n"
        assertTrue(storage.write(text))
        assertEquals(text, storage.read())
        assertEquals(text, file.readText(Charsets.UTF_8))
        assertTrue(file.parentFile!!.isDirectory)
        assertTrue(file.isFile)
        assertFalse(staged(file).exists())
        assertFalse(backup(file).exists())
    }

    @Test fun `a shorter record replaces a longer one without leaving an old tail`() {
        val file = careFile()
        val storage = FileCareStorage(file)
        val longer = "mera-care/1\nday=2026-12-19\ncoins=12345\nstock=orange:12,boba:34,berry:56,matcha:78\nend\n"
        val shorter = "mera-care/1\nday=2026-12-20\ncoins=1\nend\n"
        assertTrue(storage.write(longer))
        assertTrue(storage.write(shorter))
        assertEquals(shorter, storage.read())
        assertEquals(shorter, file.readText(Charsets.UTF_8))
        assertEquals(shorter.toByteArray(Charsets.UTF_8).size, file.length().toInt())
        assertFalse(staged(file).exists())
    }

    @Test fun `unicode text survives the byte round trip unchanged`() {
        val file = careFile()
        val storage = FileCareStorage(file)
        val text = "mera-care/1\nnote=金币与心情\nend\n"
        assertTrue(storage.write(text))
        assertEquals(text, storage.read())
    }

    @Test fun `write reports false when the care folder cannot be created and changes nothing`() {
        val blocked = File(temp.root, "blocked")
        blocked.writeText("occupied")
        val storage = FileCareStorage(File(blocked, "$CARE_DIRECTORY/$CARE_FILE"))
        assertNull(storage.read())
        assertFalse(storage.write("never stored\n"))
        assertEquals("occupied", blocked.readText())
        assertFalse(blocked.isDirectory)
    }

    @Test fun `a failed staging step reports false and leaves the previous record untouched`() {
        val file = careFile()
        val storage = FileCareStorage(file)
        val old = "mera-care/1\nday=2026-12-19\ncoins=10\nend\n"
        val replacement = "mera-care/1\nday=2026-12-19\ncoins=20\npetted=true\nend\n"
        assertTrue(storage.write(old))

        // Block the temporary sibling path so the write cannot even be staged.
        val obstruction = staged(file)
        assertTrue(obstruction.mkdir())
        File(obstruction, "keep").writeText("occupied")
        assertFalse(storage.write(replacement))
        assertEquals(old, storage.read())
        assertEquals(old, file.readText())

        obstruction.deleteRecursively()
        assertTrue(storage.write(replacement))
        assertEquals(replacement, storage.read())
        assertFalse(staged(file).exists())
    }

    @Test fun `preserveUnreadable copies the damaged text beside the record without touching it`() {
        val file = careFile()
        val storage = FileCareStorage(file)
        val damaged = "mera-care/1\nday=2026-12-19\ncoins=10\n" // cut off: no end marker
        assertTrue(storage.write(damaged))
        assertFalse(backup(file).exists())

        assertTrue(storage.preserveUnreadable(damaged))
        assertEquals(damaged, backup(file).readText(Charsets.UTF_8))
        assertEquals(damaged, storage.read())
        assertFalse(staged(backup(file)).exists())
    }

    @Test fun `an empty file on disk is treated as damaged and kept before it is replaced`() {
        val file = careFile()
        assertTrue(file.parentFile!!.mkdirs())
        assertTrue(file.createNewFile())
        assertEquals(0L, file.length())

        val day = LocalDate.of(2026, 12, 19)
        val engine = CareEngine(FileCareStorage(file), { day }, Dispatchers.Unconfined)
        runBlocking {
            assertEquals(CareState(day = day), engine.load())
            assertEquals("loading must leave the empty record in place", 0L, file.length())
            assertEquals(CareResult.PETTED, engine.pet())
            assertTrue(backup(file).isFile)
            assertEquals("", backup(file).readText())
            assertEquals(engine.state.value, CareCodec.decode(file.readText()))
        }
    }

    @Test fun `a failed backup stops the engine from replacing a damaged file until the backup succeeds`() {
        val file = careFile()
        assertTrue(file.parentFile!!.mkdirs())
        val damaged = "mera-care/1\nday=2026-12-19\ncoins=10\n" // no end marker, so unreadable
        file.writeText(damaged)

        // A directory in the backup path makes preserveUnreadable fail at the rename step.
        val blockedBackup = backup(file)
        assertTrue(blockedBackup.mkdir())
        File(blockedBackup, "occupied").writeText("blocked")

        val day = LocalDate.of(2026, 12, 19)
        val engine = CareEngine(FileCareStorage(file), { day }, Dispatchers.Unconfined)
        runBlocking {
            assertEquals(CareState(day = day), engine.load())
            assertEquals("loading must not replace the damaged record", damaged, file.readText())
            assertEquals(CareResult.ERROR, engine.pet())
            assertEquals("the original record stays when its backup cannot be kept", damaged, file.readText())
            assertEquals(CareState(day = day), engine.state.value)

            blockedBackup.deleteRecursively()
            assertEquals(CareResult.PETTED, engine.pet())
            assertEquals(damaged, blockedBackup.readText(Charsets.UTF_8))
            val committed = CareState(day = day, coins = PET_REWARD, petted = true)
            assertEquals(committed, engine.state.value)
            assertEquals(committed, CareCodec.decode(file.readText()))
        }
    }

    @Test fun `the engine persists across instances and rolls a real file over the day`() {
        val file = careFile()
        val day1 = LocalDate.of(2026, 12, 19)
        val day2 = day1.plusDays(1)
        runBlocking {
            val first = CareEngine(FileCareStorage(file), { day1 }, Dispatchers.Unconfined)
            assertEquals(CareResult.PETTED, first.pet())
            assertEquals(CareResult.BOUGHT, first.buy(Drink.ORANGE))
            val saved = first.state.value!!
            assertEquals(
                CareState(
                    day = day1,
                    coins = 4,
                    petted = true,
                    bought = true,
                    stock = mapOf(Drink.ORANGE to 1),
                ),
                saved,
            )
            assertEquals(saved, CareCodec.decode(file.readText()))

            val reopened = CareEngine(FileCareStorage(file), { day1 }, Dispatchers.Unconfined)
            assertEquals(saved, reopened.load())
            assertEquals(CareResult.SOLD_OUT, reopened.buy(Drink.BOBA))
            assertEquals(saved, reopened.state.value)
            assertEquals(saved, CareCodec.decode(file.readText()))

            val nextDay = CareEngine(FileCareStorage(file), { day2 }, Dispatchers.Unconfined)
            val rolled = nextDay.load()
            assertEquals(
                CareState(day = day2, coins = 4, stock = mapOf(Drink.ORANGE to 1)),
                rolled,
            )
            assertEquals(rolled, CareCodec.decode(file.readText()))

            assertEquals(CareResult.PETTED, nextDay.pet())
            assertEquals(CareResult.BOUGHT, nextDay.buy(Drink.BERRY))
            assertEquals(CareResult.SERVED, nextDay.serve(Drink.ORANGE))
            val today = CareState(
                day = day2,
                coins = 6,
                petted = true,
                bought = true,
                stock = mapOf(Drink.BERRY to 1),
                todayDrink = Drink.ORANGE,
            )
            assertEquals(today, nextDay.state.value)
            assertEquals(CareMood.HAPPY, nextDay.state.value!!.mood)
            assertEquals(today, CareCodec.decode(file.readText()))
            assertFalse(staged(file).exists())
        }
    }
}
