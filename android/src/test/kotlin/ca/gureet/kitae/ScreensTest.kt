// SPDX-License-Identifier: GPL-3.0-or-later

package ca.gureet.kitae

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import ca.gureet.kitae.app.AppState
import ca.gureet.kitae.app.DeletedSet
import ca.gureet.kitae.app.ExerciseDetails
import ca.gureet.kitae.app.KamaeRoot
import ca.gureet.kitae.app.Navigator
import ca.gureet.kitae.app.Route
import ca.gureet.kitae.app.Tab
import ca.gureet.kitae.app.TextSize
import ca.gureet.kitae.exercises.ExercisePageScreen
import ca.gureet.kitae.model.AppSettings
import ca.gureet.kitae.model.AppTheme
import ca.gureet.kitae.model.BodyLog
import ca.gureet.kitae.model.WeightFormatter
import ca.gureet.kitae.ui.theme.KamaeTheme
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Kamae's screens drawn off screen, light and dark, to compare with the Kamae canvas, and what
 * tapping them asks for. They're drawn on Android 14, as Robolectric needs Java 21 for later ones
 * and the build runs on Java 17. `./gradlew :android:recordRoborazziDebug` saves the pictures under
 * android/build/outputs/roborazzi.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-xhdpi")
class ScreensTest {
    private companion object {
        /** Partway through the move, as the figure is between its keyframes. */
        const val FIGURE_AT = 0.3
    }

    @get:Rule
    val compose = createComposeRule()

    private val actions = RecordedActions()

    private fun show(state: AppState, theme: AppTheme = AppTheme.Light, navigator: Navigator = Navigator()) {
        compose.setContent {
            KamaeTheme(theme) {
                KamaeRoot(state, AppSettings(), actions, SamplePages, frozenNow = Samples.NOW, navigator = navigator, figureAt = FIGURE_AT)
            }
        }
        compose.waitForIdle()
    }

    /** [tab] showing, with [routes] opened on it. */
    private fun on(tab: Tab, vararg routes: Route) = Navigator(tab).apply { stack(tab).addAll(routes) }

    /** The whole screen, sheets and dialogs too. */
    @OptIn(ExperimentalRoborazziApi::class)
    private fun capture(name: String) = captureScreenRoboImage("build/outputs/roborazzi/$name.png")

    @Test
    fun today() {
        show(Samples.today)
        capture("today")
        compose.onNodeWithText("Pull A").performClick()
        compose.onNodeWithText("Start").performClick()
        assertEquals(listOf("pickDay 2", "start Push A"), actions.calls)
    }

    @Test
    fun todayWithoutAPlan() {
        show(Samples.today.copy(plan = null))
        capture("today-no-plan")
        compose.onNodeWithText("Start an empty workout").performClick()
        compose.onNodeWithText("Choose a plan").performClick()
        assertEquals(listOf("startEmpty", "choosePlan true"), actions.calls)
    }

    @Test
    fun anEmptyWorkoutAfterADay() {
        show(Samples.inProgress.copy(isWorkoutPresented = false))
        compose.onNodeWithText("or start an empty workout").performClick()
        compose.waitForIdle()
        capture("today-then-empty")
        compose.onNodeWithText("Keep as skipped").performClick()
        assertEquals(listOf("finishAndStart KeepSkipped empty"), actions.calls)
    }

    @Test
    fun emptyWorkout() {
        show(Samples.emptyWorkout)
        capture("workout-empty")
        compose.onNodeWithText("Add exercise").performClick()
        compose.waitForIdle()
        capture("workout-picker")
        compose.onAllNodesWithText("Pec Dec")[0].performClick()
        assertEquals(listOf("addExercise 102"), actions.calls)
    }

    @Test
    fun finishingAnEmptyWorkout() {
        show(Samples.emptyWorkoutDone)
        compose.onNodeWithText("Finish").performClick()
        compose.waitForIdle()
        capture("finish-empty")
        compose.onNodeWithText("Every set is done. Finish now, or cancel to add more exercises.").assertExists()
        compose.onNodeWithText("Finish workout").performClick()
        assertEquals(listOf("finish KeepSkipped false"), actions.calls)
    }

    @Test
    fun finishingAnEmptyWorkoutWithNothingInIt() {
        show(Samples.emptyWorkout)
        compose.onNodeWithText("Finish").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("There's nothing in this workout yet, so finishing discards it.").assertExists()
        compose.onNodeWithText("Discard workout").performClick()
        assertEquals(listOf("finish Discard false"), actions.calls)
    }

    @Test
    fun todayDark() {
        show(Samples.today, AppTheme.Dark)
        capture("today-dark")
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-mdpi")
    fun todayOnATablet() {
        show(Samples.today)
        capture("today-tablet")
    }

    @Test
    fun workout() {
        show(Samples.inProgress)
        capture("workout")
        compose.onNodeWithContentDescription("Pause rest").performClick()
        compose.onNodeWithContentDescription("15 seconds more").performClick()
        compose.onAllNodesWithContentDescription("Mark set 01 done")[0].performClick()
        assertEquals(listOf("pauseRest", "addRest 15", "toggleDone 106"), actions.calls)
        // What the exercise was last time, on any day, under its name.
        compose.onNodeWithText("Last · Oct 7 · 57.5 kg × 10, 10, 8").assertExists()
        // The day's exercises can be replaced or skipped, but not taken out: that's for the plan.
        compose.onNodeWithContentDescription("More for Incline Bench").performClick()
        compose.onNodeWithText("Replace").assertExists()
        compose.onNodeWithText("Skip").assertExists()
        compose.onAllNodesWithText("Remove from workout").assertCountEquals(0)
    }

    @Test
    fun replacingAnExercise() {
        val navigator = Navigator()
        show(Samples.inProgress, navigator = navigator)
        compose.onNodeWithContentDescription("More for Incline Bench").performClick()
        compose.onNodeWithText("Replace").performClick()
        compose.waitForIdle()
        assertEquals(Route.ReplacePicker(1), navigator.workoutStack.last())
        capture("workout-replace")
        compose.onNodeWithText("Replace Incline Bench").assertExists()
        compose.onAllNodesWithText("Pec Dec")[0].performClick()
        assertEquals(listOf("replaceExercise 1 102"), actions.calls)
    }

    @Test
    fun skippingAnExercise() {
        show(Samples.inProgress)
        compose.onNodeWithContentDescription("More for Incline Bench").performClick()
        compose.onNodeWithText("Skip").performClick()
        assertEquals(listOf("setSkipped 1 true"), actions.calls)
    }

    @Test
    fun aSkippedExerciseShowsOnlyWhatWasDone() {
        val skipped = Samples.workout.exercises[2]
        show(Samples.inProgress.copy(workout = Samples.workout.copy(skipped = setOf(skipped.exercise.id))))
        capture("workout-skipped")
        compose.onNodeWithText("Skipped · 3 sets").performClick()
        assertEquals(listOf("setSkipped ${skipped.exercise.id} false"), actions.calls)
    }

    /** The workout just after a set was deleted, as deletion [number], with its clock stopped to step through Undo. */
    private fun showDeleted(number: Int) {
        val set = Samples.workout.exercises[2].sets[1]
        compose.mainClock.autoAdvance = false
        show(Samples.inProgress.copy(workout = Samples.workout.copy(deleted = DeletedSet(number, set))))
        compose.mainClock.advanceTimeBy(1_000)
    }

    /** Undo shows above the rest timer and Finish after a set is deleted, and puts the set back. */
    @Test
    fun undoAfterDeletingASet() {
        showDeleted(1)
        capture("workout-undo")
        compose.onNodeWithText("Set deleted").assertExists()
        compose.onNodeWithContentDescription("Skip rest").assertExists()
        compose.onNodeWithText("Undo").performClick()
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(listOf("undoDelete"), actions.calls)
    }

    @Test
    fun undoGoesAfterFiveSeconds() {
        showDeleted(3)
        compose.mainClock.advanceTimeBy(5_000)
        assertEquals(listOf("forgetDeleted 3"), actions.calls)
        compose.onNodeWithText("Set deleted").assertDoesNotExist()
    }

    @Test
    fun aNewBestIsMarkedOnItsSet() {
        show(Samples.emptyWorkoutDone.copy(workout = Samples.emptyWorkoutDone.workout!!.copy(bestSetIds = setOf(200))))
        compose.onNodeWithText("new best").assertExists()
        capture("workout-new-best")
    }

    @Test
    fun aSetThatIsntABestHasNoMark() {
        show(Samples.emptyWorkoutDone)
        compose.onAllNodesWithText("new best").assertCountEquals(0)
    }

    @Test
    fun removingAnExerciseFromAnEmptyWorkout() {
        show(Samples.emptyWorkoutDone)
        compose.onNodeWithContentDescription("More for Incline Bench").performClick()
        compose.onNodeWithText("Remove from workout").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Its set will be removed from this workout.").assertExists()
        compose.onNodeWithText("Remove from workout").performClick()
        assertEquals(listOf("removeExercise 1"), actions.calls)
    }

    @Test
    fun swipingASetAwayDeletesIt() {
        show(Samples.emptyWorkoutDone)
        // From the set's done button, at the end of its row, to the other side of the screen.
        val done = compose.onNodeWithContentDescription("Mark set 01", substring = true).fetchSemanticsNode().boundsInRoot
        compose.onRoot().performTouchInput {
            swipe(done.center, Offset(24f, done.center.y), durationMillis = 400)
        }
        compose.waitForIdle()
        assertEquals(listOf("deleteSet 200"), actions.calls)
    }

    /** Where a set's row is: its done button, at the end of it. */
    private fun rowOfSet(label: String, exercise: Int = 0) =
        compose.onAllNodesWithContentDescription("Mark set $label", substring = true)[exercise].fetchSemanticsNode().boundsInRoot.center

    @Test
    fun swipingASetFromItsFieldsDeletesIt() {
        show(Samples.emptyWorkoutDone)
        val row = rowOfSet("01")
        compose.onRoot().performTouchInput {
            swipe(Offset(width * 0.7f, row.y), Offset(24f, row.y), durationMillis = 300)
        }
        compose.waitForIdle()
        assertEquals(listOf("deleteSet 200"), actions.calls)
    }

    @Test
    fun swipingASetOfADaysWorkoutDeletesIt() {
        show(Samples.inProgress)
        val row = rowOfSet("01")
        compose.onRoot().performTouchInput {
            swipe(Offset(width * 0.7f, row.y), Offset(24f, row.y), durationMillis = 300)
        }
        compose.waitForIdle()
        assertEquals(1, actions.calls.size)
        assertTrue(actions.calls.single().startsWith("deleteSet "))
    }

    /** A set goes only once it's let go: sliding it back keeps it. */
    @Test
    fun slidingASetBackKeepsIt() {
        show(Samples.emptyWorkoutDone)
        val row = rowOfSet("01")
        compose.onRoot().performTouchInput {
            down(row)
            repeat(20) { moveBy(Offset(-width * 0.035f, 0f), delayMillis = 16) }
        }
        compose.waitForIdle()
        assertEquals(emptyList<String>(), actions.calls)
        compose.onRoot().performTouchInput {
            repeat(20) { moveBy(Offset(width * 0.035f, 0f), delayMillis = 32) }
            advanceEventTime(200)
            up()
        }
        compose.waitForIdle()
        assertEquals(emptyList<String>(), actions.calls)
    }

    @Test
    fun swipingASetAfterScrollingFromIt() {
        show(Samples.inProgress)
        // A set of the second exercise, which stays on screen.
        fun row() = rowOfSet("01", exercise = 1)
        val before = row()
        compose.onRoot().performTouchInput { swipe(before, before - Offset(0f, 200f), durationMillis = 400) }
        compose.waitForIdle()
        val after = row()
        assertTrue("A drag up from a set didn't scroll", after.y < before.y - 50f)
        compose.onRoot().performTouchInput { swipe(after, Offset(24f, after.y), durationMillis = 300) }
        compose.waitForIdle()
        assertEquals(1, actions.calls.size)
        assertTrue(actions.calls.single().startsWith("deleteSet "))
    }

    /** Deleting the set being typed in ends the typing, so Finish comes back. */
    @Test
    fun deletingASetWhileTypingInItBringsFinishBack() {
        var state by mutableStateOf(Samples.emptyWorkoutDone)
        compose.setContent {
            KamaeTheme(AppTheme.Light) {
                KamaeRoot(state, AppSettings(), actions, SamplePages, frozenNow = Samples.NOW, navigator = Navigator(), figureAt = FIGURE_AT)
            }
        }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("reps").performClick()
        compose.waitForIdle()
        compose.onAllNodesWithText("Finish").assertCountEquals(0)
        state = Samples.emptyWorkout
        compose.waitForIdle()
        compose.onNodeWithText("Finish").assertExists()
    }

    @Test
    fun workoutDark() {
        show(Samples.inProgress, AppTheme.Dark)
        capture("workout-dark")
    }

    @Test
    fun setOptions() {
        show(Samples.inProgress)
        compose.onAllNodesWithContentDescription("Set 03 options")[1].performClick()
        compose.waitForIdle()
        capture("set-options")
        compose.onNodeWithText("Failure").performClick()
        assertTrue(actions.calls.single().startsWith("updateSet 105 SetDraft(reps=12, weightKg=20.0, type=Failure"))
    }

    @Test
    fun finishing() {
        show(Samples.inProgress)
        compose.onNodeWithContentDescription("Finish workout").performClick()
        compose.waitForIdle()
        capture("finish")
        compose.onNodeWithText("Keep as skipped").performClick()
        assertEquals(listOf("finish KeepSkipped false"), actions.calls)
    }

    @Test
    fun minimized() {
        show(Samples.inProgress.copy(isWorkoutPresented = false))
        capture("minimized")
        compose.onNodeWithText("23:40 · 6/15 sets").performClick()
        assertEquals(listOf("presentWorkout true"), actions.calls)
    }

    @Test
    fun choosingAPlan() {
        show(Samples.today.copy(isChoosingPlan = true))
        compose.waitForIdle()
        capture("plans")
        compose.onNodeWithText("Upper Lower").performClick()
        assertEquals(listOf("selectPlan 2"), actions.calls)
    }

    @Test
    fun history() {
        show(Samples.inProgress.copy(isWorkoutPresented = false), navigator = on(Tab.History))
        capture("history")
        compose.onNodeWithText(".in progress · 6/15 sets").performClick()
        assertEquals(listOf("presentWorkout true"), actions.calls)
    }

    @Test
    fun historyDark() {
        show(Samples.inProgress.copy(isWorkoutPresented = false), AppTheme.Dark, on(Tab.History))
        capture("history-dark")
    }

    @Test
    fun pastWorkout() {
        show(Samples.today, navigator = on(Tab.History, Route.PastWorkout(6)))
        capture("past-workout")
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Delete workout").performClick()
        compose.waitForIdle()
        capture("past-workout-delete")
    }

    @Test
    fun pastWorkoutCanBeFixed() {
        show(Samples.today, navigator = on(Tab.History, Route.PastWorkout(6)))
        compose.onNodeWithText("Edit").performClick()
        compose.waitForIdle()
        capture("past-workout-edit")
        compose.onAllNodesWithContentDescription("Mark set 01 not done")[0].performClick()
        compose.onNodeWithText("Done").performClick()
        compose.waitForIdle()
        // Samples answer as the latest workout of its day would, so Done asks about the plan.
        capture("past-workout-update-day")
        compose.onNodeWithText("Update Pull A").performClick()
        compose.waitForIdle()
        assertEquals(3, actions.calls.size)
        assertTrue(actions.calls[0].startsWith("setPastSetDone ") && actions.calls[0].endsWith(" false"))
        assertEquals(listOf("endEditing 6 true", "updatePlanFrom 6 []"), actions.calls.drop(1))
        // Editing has ended: the page is as it was.
        compose.onNodeWithText("Edit").assertExists()
    }

    @Test
    fun exercises() {
        show(Samples.today, navigator = on(Tab.Exercises))
        capture("exercises")
    }

    /** Types [text] into the search over the sample exercises. */
    private fun searchFor(text: String) {
        compose.onNodeWithContentDescription("Search ${Samples.exerciseList.exercises.size} exercises").performTextReplacement(text)
        compose.waitForIdle()
    }

    @Test
    fun searchingExercises() {
        show(Samples.today, navigator = on(Tab.Exercises))
        searchFor("db bench")
        capture("exercises-search")
        compose.onNodeWithText(".matches").assertExists()
        compose.onNodeWithText("Dumbbell Bench Press").assertExists()
        compose.onAllNodesWithText(".chest").assertCountEquals(0)
    }

    @Test
    fun aSearchThatFindsNothingOffersToMakeIt() {
        show(Samples.today, navigator = on(Tab.Exercises))
        searchFor("zzqx")
        compose.onNodeWithText("No “zzqx”").assertExists()
        compose.onAllNodesWithText(".matches").assertCountEquals(0)
    }

    @Test
    fun exercisePage() {
        show(Samples.today, navigator = on(Tab.Exercises, Route.ExercisePage(101)))
        capture("exercise")
        // The name, the muscles, the chart and two records, then three rows, all closed.
        compose.onNodeWithText("Chest · rest 1:30").assertExists()
        compose.onNodeWithContentDescription("Works most: ", substring = true).assertExists()
        compose.onNodeWithContentDescription("Heaviest set, ", substring = true).assertExists()
        compose.onNodeWithContentDescription("Estimated one-rep max, ", substring = true).assertExists()
        for (row in listOf("Best by reps", "How to", "Recent workouts")) {
            compose.onNodeWithText(row).assert(fold("Closed"))
        }
        compose.onAllNodesWithContentDescription("Step 1: ", substring = true).assertCountEquals(0)
    }

    @Test
    fun exercisePageDark() {
        show(Samples.today, AppTheme.Dark, on(Tab.Exercises, Route.ExercisePage(101)))
        capture("exercise-dark")
    }

    @Test
    fun exercisePageCharts() {
        show(Samples.today, navigator = on(Tab.Exercises, Route.ExercisePage(101)))
        // It opens on three months, and switches to the estimated one-rep max and to a month.
        compose.onNodeWithText(".heaviest set").assertExists()
        compose.onNodeWithText("Est. 1RM").performClick()
        compose.waitForIdle()
        compose.onNodeWithText(".estimated 1RM").assertExists()
        compose.onNodeWithText("1M").performClick()
        compose.waitForIdle()
        capture("exercise-estimated-max")
        // Incline Bench's best at ten and at twelve reps, once Best by reps is open.
        compose.onAllNodesWithText("10 reps").assertCountEquals(0)
        compose.onNodeWithText("Best by reps").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Best by reps").assert(fold("Open"))
        compose.onNodeWithText("10 reps").assertExists()
        compose.onNodeWithText("12 reps").assertExists()
    }

    /** The rows open and close on a tap, and each stays as it was left while the page is open. */
    @Test
    fun exercisePageRowsOpenAndClose() {
        show(Samples.today, navigator = on(Tab.Exercises, Route.ExercisePage(101)))
        compose.onNodeWithText("How to").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("How to").assert(fold("Open"))
        compose.onNodeWithContentDescription("Step 1: ", substring = true).assertExists()
        compose.onNodeWithText("Best by reps").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("How to").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("How to").assert(fold("Closed"))
        compose.onNodeWithText("Best by reps").assert(fold("Open"))
        compose.onAllNodesWithContentDescription("Step 1: ", substring = true).assertCountEquals(0)
    }

    /** Recent workouts lists the latest three, and Show more the rest of the five. */
    @Test
    fun recentWorkoutsShowThreeThenMore() {
        val navigator = on(Tab.Exercises, Route.ExercisePage(101))
        show(Samples.today, navigator = navigator)
        compose.onNodeWithText("Recent workouts").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onAllNodesWithText("· Push A", substring = true).assertCountEquals(3)
        compose.onNodeWithText("Show more").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onAllNodesWithText("· Push A", substring = true).assertCountEquals(5)
        compose.onAllNodesWithText("Show more").assertCountEquals(0)
        compose.onAllNodesWithText("· Push A", substring = true)[0].performClick()
        compose.waitForIdle()
        assertEquals(Route.PastWorkout(20), navigator.stack(Tab.Exercises).last())
    }

    /** An exercise never done: its name and muscles, How to open, and a line about its progress. */
    @Test
    fun anExerciseNeverDone() {
        compose.setContent {
            KamaeTheme {
                ExercisePageScreen(
                    ExerciseDetails(Samples.inclineBench.exercise, emptyList()),
                    loaded = true,
                    formatter = WeightFormatter(),
                    defaultRestSeconds = 120,
                    today = 20_748L,
                    canDelete = true,
                    onOpen = {},
                    onBack = {},
                    onSave = { _, id -> id },
                    onDelete = {},
                    library = Samples.library,
                    figureAt = FIGURE_AT,
                )
            }
        }
        compose.waitForIdle()
        capture("exercise-never-done")
        compose.onNodeWithText("Its progress shows here after your first workout with it.").assertExists()
        compose.onNodeWithContentDescription("Works most: ", substring = true).assertExists()
        compose.onNodeWithText("How to").assert(fold("Open"))
        compose.onNodeWithContentDescription("Step 1: ", substring = true).assertExists()
        compose.onAllNodesWithText("Recent workouts").assertCountEquals(0)
        compose.onAllNodesWithText("Best by reps").assertCountEquals(0)
        compose.onAllNodesWithText(".heaviest set").assertCountEquals(0)
    }

    @Test
    fun howToDoIt() {
        show(Samples.today, navigator = on(Tab.Exercises, Route.ExercisePage(101)))
        openHowTo()
        capture("exercise-how-to")
    }

    @Test
    fun howToDoItDark() {
        show(Samples.today, AppTheme.Dark, on(Tab.Exercises, Route.ExercisePage(101)))
        openHowTo()
        capture("exercise-how-to-dark")
    }

    /** Opens How to and scrolls to its first step. */
    private fun openHowTo() {
        compose.onNodeWithText("How to").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Step 1: ", substring = true).performScrollTo()
        compose.waitForIdle()
    }

    /** A folded row that TalkBack reads as a button, open or closed. */
    private fun fold(state: String) =
        SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, state) and
            SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)

    /** Edit, the note and the reference link are in the bar's menu. */
    @Test
    fun exercisePageMenu() {
        show(Samples.today, navigator = on(Tab.Exercises, Route.ExercisePage(101)))
        compose.onNodeWithContentDescription("Options").performClick()
        compose.waitForIdle()
        capture("exercise-menu")
        compose.onNodeWithText("Edit").assertExists()
        compose.onNodeWithText("See it done").assertExists()
        compose.onNodeWithText("Change the note").assertExists()
    }

    @Test
    fun writingANote() {
        show(Samples.today.copy(notes = emptyMap()), navigator = on(Tab.Exercises, Route.ExercisePage(101)))
        compose.onNodeWithContentDescription("Options").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Add a note").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Seat height, grip, anything to remember").performTextReplacement("Pins on 5")
        compose.waitForIdle()
        capture("note")
        compose.onNodeWithText("Save").performClick()
        compose.waitForIdle()
        assertEquals(listOf("saveNote 101 Pins on 5"), actions.calls)
    }

    @Test
    fun exerciseEditor() {
        show(Samples.today, navigator = on(Tab.Exercises, Route.ExercisePage(101)))
        compose.onNodeWithContentDescription("Options").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Edit").performClick()
        compose.waitForIdle()
        capture("exercise-editor")
    }

    @Test
    fun planEditor() {
        show(Samples.today, navigator = on(Tab.Today, Route.PlanEditor(1, 1)))
        capture("plan-editor")
        compose.onAllNodesWithText("Add set")[0].performClick()
        assertEquals(listOf("addPlannedSet 1 SetDraft(reps=10, weightKg=20.0, type=Standard, restSeconds=null)"), actions.calls)
    }

    @Test
    fun plannedSet() {
        show(Samples.today, navigator = on(Tab.Today, Route.PlanEditor(1, 1)))
        compose.onAllNodesWithText("10 × 20.0 kg")[0].performClick()
        compose.waitForIdle()
        capture("planned-set")
    }

    @Test
    fun picker() {
        show(Samples.today, navigator = on(Tab.Today, Route.PlanEditor(1, 1), Route.Picker(1, 1)))
        capture("picker")
        compose.onNodeWithText("Lat Pull-down").performClick()
        compose.waitForIdle()
        assertEquals(listOf("addExerciseToDay 1 122"), actions.calls)
    }

    @Test
    fun pickingASearchsBestMatch() {
        show(Samples.today, navigator = on(Tab.Today, Route.PlanEditor(1, 1), Route.Picker(1, 1)))
        searchFor("lat pulldown")
        capture("picker-search")
        compose.onNodeWithText(".matches").assertExists()
        compose.onAllNodesWithText(".recent").assertCountEquals(0)
        compose.onNodeWithText("Lat Pull-down").performClick()
        compose.waitForIdle()
        assertEquals(listOf("addExerciseToDay 1 122"), actions.calls)
    }

    @Test
    fun you() {
        show(Samples.today, navigator = on(Tab.You))
        capture("you")
    }

    @Test
    fun youDark() {
        show(Samples.today, AppTheme.Dark, on(Tab.You))
        capture("you-dark")
    }

    @Test
    fun todayAfterAWorkout() {
        show(Samples.today.copy(doneToday = listOf(Samples.history[1]), doneTodaySets = mapOf(6L to Samples.pullSets())))
        compose.onNodeWithText(".done today").performScrollTo()
        compose.waitForIdle()
        capture("today-done")
        compose.onNodeWithText("44 min · 15/15 sets").performClick()
        compose.waitForIdle()
        capture("today-done-opened")
    }

    @Test
    fun summary() {
        show(Samples.today.copy(finishedWorkoutId = 6))
        compose.waitForIdle()
        capture("summary")
        compose.onNodeWithText("Done").performClick()
        compose.waitForIdle()
        assertEquals(listOf("closeSummary"), actions.calls)
    }

    @Test
    fun summaryDark() {
        show(Samples.today.copy(finishedWorkoutId = 6), AppTheme.Dark)
        compose.waitForIdle()
        capture("summary-dark")
    }

    @Test
    fun summaryWithoutAWeight() {
        show(Samples.today.copy(finishedWorkoutId = 6, bodyLog = BodyLog()))
        compose.waitForIdle()
        capture("summary-no-weight")
    }

    @Test
    fun body() {
        show(Samples.today, navigator = on(Tab.You, Route.Body))
        capture("body")
        compose.onNodeWithContentDescription("Add weigh-in").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Weight").performTextReplacement("78,1")
        compose.waitForIdle()
        capture("weigh-in")
        compose.onNodeWithText("Save").performClick()
        compose.waitForIdle()
        assertTrue(actions.calls.single().startsWith("saveWeighIn"))
    }

    @Test
    fun bodyEmpty() {
        show(Samples.today.copy(bodyLog = BodyLog()), AppTheme.Dark, on(Tab.You, Route.Body))
        capture("body-empty-dark")
    }

    @Test
    fun youWithoutAWeight() {
        show(Samples.today.copy(bodyLog = BodyLog()), navigator = on(Tab.You))
        capture("you-no-weight")
    }

    @Test
    fun welcome() {
        show(Samples.today.copy(plan = null, isWelcoming = true))
        capture("welcome")
        compose.onNodeWithText("Get started").performClick()
        assertEquals(listOf("finishWelcome"), actions.calls)
    }

    @Test
    fun settingsAppearance() {
        show(Samples.backedUp, AppTheme.Dark, on(Tab.You, Route.Settings))
        compose.onNodeWithText("Same text size as phone").performScrollTo()
        compose.waitForIdle()
        capture("settings-appearance-dark")
        compose.onNodeWithText("Same text size as phone").performClick()
        assertTrue(actions.calls.single().startsWith("setTextSize "))
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    fun largestText() {
        compose.setContent {
            KamaeTheme(AppTheme.Light, TextSize.Largest) {
                KamaeRoot(Samples.inProgress, AppSettings(), actions, SamplePages, frozenNow = Samples.NOW, figureAt = FIGURE_AT)
            }
        }
        compose.waitForIdle()
        capture("workout-largest-text")
    }

    @Test
    fun settings() {
        show(Samples.backedUp, navigator = on(Tab.You, Route.Settings))
        capture("settings")
        compose.onNodeWithText("lb").performClick()
        assertTrue(actions.calls.single().startsWith("updateSettings AppSettings(unit=Pounds"))
    }
}
