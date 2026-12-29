package splittheline.scanner

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import splittheline.core.Venue
import splittheline.core.Venue.A
import splittheline.core.Venue.BLUE_02
import splittheline.core.Venue.E
import splittheline.core.scanner.LocalSnapshot.Status
import splittheline.core.scanner.Phase
import splittheline.scanner.ui.PhoneActions
import splittheline.scanner.ui.Screens

/** The real screens, with a camera that is not allowed, so that the test decides what is shown to it. */
class ScreensTest {
    @get:Rule val compose = createComposeRule()

    private val phone = DeskPhone(InstrumentationRegistry.getInstrumentation().targetContext, "test-screens")
    private var confirmations = 0
    private var personIsRight = true
    private val saved = mutableListOf<Pair<String, ByteArray>>()

    @Before
    fun newPhone() {
        phone.erase()
        phone.start()
    }

    @After
    fun forget() {
        phone.close()
        phone.erase()
    }

    @Test
    fun everyAnswerSaysOneThingAndHasToBeCleared() {
        val venue = join(A)
        show()
        compose.onNodeWithText("Scanner A").assertIsDisplayed()

        ticket(venue.ticket(145))
        compose.onNode(hasText("Admit") and hasText("145") and hasText("Blue\u00a002") and spokenAtOnce)
            .assertIsDisplayed()
        compose.onNodeWithText("Next ticket").assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithText("Admit").assertDoesNotExist()
        phone.takeAway()

        ticket(venue.ticket(145))
        compose.onNode(hasText("Already used") and spokenAtOnce).assertIsDisplayed()
        phone.takeAway()
        ticket(venue.ticket(300))
        compose.onNode(hasText("Go to Blue\u00a003") and spokenAtOnce).assertIsDisplayed()
        phone.takeAway()
        ticket(Venue.northLawn().ticket(1))
        compose.onNode(hasText("Cannot verify") and spokenAtOnce).assertIsDisplayed()
    }

    @Test
    fun aLaneIsOnlyGivenAwayByAPersonWhoCanUnlockThePhone() {
        val venue = join(A)
        val request = Venue.bytes {
            splittheline.core.TransferRequest.create(
                venue.manifest(), BLUE_02, A, E, ByteArray(16), Venue.signer(E),
            ).encoded()
        }
        show()
        compose.onNodeWithText("Lanes and handover").performClick()
        compose.onNodeWithText("Blue\u00a002").performClick()
        compose.onNodeWithText("Give this lane to a spare").performClick()
        phone.show(request)
        compose.onNodeWithText("Give Blue\u00a002 to E?").assertIsDisplayed()
        compose.onNodeWithText("This cannot be undone").performScrollTo().assertIsDisplayed()

        personIsRight = false
        compose.onNodeWithText("Give Blue\u00a002 to E").performClick()
        phone.settle()
        assertEquals(1, confirmations)
        assertEquals(Status.ACTIVE, phone.status(BLUE_02))

        personIsRight = true
        compose.onNodeWithText("Give Blue\u00a002 to E").performClick()
        phone.settle()
        assertEquals(Status.SENT_UNCONFIRMED, phone.status(BLUE_02))
        compose.onNode(hasContentDescription("Handover code of Blue\u00a002, for phone E")).assertExists()
        compose.onNodeWithText("Give this lane to a spare").assertDoesNotExist()
    }

    @Test
    fun aSpareChoosesTheLaneAndThePhoneThatHasIt() {
        join(E)
        show()
        compose.onNodeWithText("No lane yet. This phone sends every ticket to its sign.").assertIsDisplayed()
        compose.onNodeWithText("Lanes and handover").performClick()
        compose.onNodeWithText("Take over a lane").performClick()
        compose.onNodeWithText("Blue\u00a002").performClick()
        compose.onNodeWithText("Choose a phone").assertIsNotEnabled()
        compose.onNodeWithText("Had it at the start").performClick()
        compose.onNodeWithText("Ask phone A").assertIsEnabled().performClick()
        phone.settle()
        compose.onNode(hasContentDescription("Request for Blue\u00a002, for phone A")).assertExists()
        compose.onNodeWithText("Scan the handover code").assertIsDisplayed()
        // A has to compare this letter before it gives the lane away.
        compose.onNodeWithText("E").assertIsDisplayed()
    }

    @Test
    fun theEventIsFinishedByAPersonAndItsEvidenceIsSaved() {
        val venue = join(A)
        show()
        ticket(venue.ticket(145))
        phone.takeAway()
        compose.onNode(hasContentDescription("About this phone")).performClick()
        compose.onNodeWithText("Finish the event").performClick()
        compose.onNodeWithText("This cannot be undone").assertIsDisplayed()

        personIsRight = false
        compose.onNodeWithText("Finish the event").performClick()
        phone.settle()
        assertEquals(Phase.OPEN, phone.working.view.phase())

        personIsRight = true
        compose.onNodeWithText("Finish the event").performClick()
        phone.settle()
        compose.waitUntil(10_000) { phone.desk.evidence != null }
        compose.onNodeWithText("This phone has finished the event").assertIsDisplayed()
        compose.onNodeWithText("Show a ticket").assertDoesNotExist()
        compose.onNodeWithText("Save it as a file").assertIsEnabled().performClick()
        assertEquals("phone-A.evidence", saved.single().first)
        compose.onNodeWithText("Saved").performScrollTo().assertIsDisplayed()
    }

    /** With the largest text that Android offers nothing important may be cut off or out of reach. */
    @Test
    fun theLargestTextStillFits() {
        val venue = join(A)
        show(fontScale = 2f)
        for ((ticket, headline) in listOf(145L to "Admit", 145L to "Already used", 300L to "Go to Blue\u00a003")) {
            ticket(venue.ticket(ticket))
            compose.onNodeWithText("Next ticket").assertIsDisplayed().assertHasClickAction()
            compose.onNode(hasText(headline)).assertIsDisplayed()
            phone.takeAway()
        }
        compose.onNodeWithText("Lanes and handover").assertIsDisplayed().performClick()
        compose.onNodeWithText("Blue\u00a002").performScrollTo().performClick()
        compose.onNodeWithText("Give this lane to a spare").assertIsDisplayed()
        compose.onNodeWithText("Scan tickets").assertIsDisplayed()
    }

    @Test
    fun withoutAScreenLockNothingCanBeUsed() {
        join(A)
        show(hasScreenLock = false)
        compose.onNodeWithText("Set a screen lock").assertIsDisplayed()
        compose.onNodeWithText("Lanes and handover").assertDoesNotExist()
    }

    private val spokenAtOnce = SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion)

    private fun ticket(code: splittheline.core.Bytes) {
        phone.show(code)
        compose.waitForIdle()
    }

    private fun join(device: Int): Venue {
        val venue = Venue(UUID.randomUUID(), 1_000, 4, 2, 2) {
            if (it == device) phone.key().public else Venue.keyOf(it)
        }
        phone.join(venue.signedManifest(), venue.start())
        return venue
    }

    private fun show(hasScreenLock: Boolean = true, fontScale: Float = 1f) = compose.setContent {
        CompositionLocalProvider(
            LocalDensity provides Density(LocalDensity.current.density, fontScale),
        ) {
            Screens(
                phone.station, phone.desk,
                PhoneActions(
                    confirmPerson = { _, then ->
                        confirmations++
                        if (personIsRight) then()
                    },
                    hasScreenLock = hasScreenLock, mayUseCamera = false, askForCamera = {},
                    openSecuritySettings = {},
                    saveFile = { name, content ->
                        saved += name to content
                        phone.desk.fileSaved(true)
                    },
                    openFile = {},
                ),
            )
        }
    }
}
