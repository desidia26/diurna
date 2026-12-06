package app.diurna.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.diurna.data.ClaudeMeal
import app.diurna.data.LibraryRepository
import app.diurna.data.MealEntity
import app.diurna.domain.FoodLink

private sealed interface PasteStep {
    data class Failed(val message: String) : PasteStep
    data class Warned(val draft: MealEntity, val warnings: List<String>) : PasteStep
    data class AlreadySaved(val saved: MealEntity, val draft: MealEntity) : PasteStep
    data class Confirm(val draft: MealEntity) : PasteStep
}

/**
 * A meal pasted from a Claude chat into the food box: parsed ([ClaudeMeal]), any doubts shown,
 * then the usual meal editor as the confirm step. A re-paste of a saved plain meal can replace it,
 * which is how a meal tweaked in the chat comes back. [onSaved] gets the saved meal for servings.
 */
@Composable
internal fun ClaudeMealFlow(
    paste: FoodLink.Route.Meal,
    detailed: Boolean,
    savedMeals: List<MealEntity>,
    save: suspend (MealEntity) -> Pair<LibraryRepository.Result, MealEntity?>,
    onDismiss: () -> Unit,
    onSaved: (MealEntity) -> Unit,
) {
    fun next(draft: MealEntity): PasteStep {
        // Only a plain meal is replaced: a recipe's ingredients or a scanned barcode would be lost.
        val same = savedMeals.firstOrNull { it.name.trim().equals(draft.name, ignoreCase = true) }
        return if (same != null && same.isSimple && same.barcode == null) PasteStep.AlreadySaved(same, draft) else PasteStep.Confirm(draft)
    }
    var step by remember(paste) {
        mutableStateOf(
            when (val r = ClaudeMeal.parse(paste.text)) {
                is ClaudeMeal.Parsed.Problem -> PasteStep.Failed(r.message)
                is ClaudeMeal.Parsed.Ok -> if (r.warnings.isNotEmpty()) PasteStep.Warned(r.meal, r.warnings) else next(r.meal)
            },
        )
    }
    when (val s = step) {
        is PasteStep.Failed -> AlertDialog(
            onDismissRequest = onDismiss,
            modifier = Modifier.testTag("claudeMealFailed"),
            title = { Text("Couldn't read that meal") },
            text = { Text(s.message) },
            confirmButton = { TextButton(onClick = onDismiss) { Text("OK") } },
        )
        is PasteStep.Warned -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Check this meal") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    s.warnings.forEach { Text(it) }
                    Hint("You can still save it as sent, or fix it on the next screen.")
                }
            },
            confirmButton = { TextButton(onClick = { step = next(s.draft) }) { Text("Continue") } },
            dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        )
        is PasteStep.AlreadySaved -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Already in your meals") },
            text = {
                Text(
                    "You have “${s.saved.name}” saved (${s.saved.kcal} kcal). Replace it with this one " +
                        "(${s.draft.kcal} kcal)? Days already logged keep their numbers.",
                )
            },
            confirmButton = { TextButton(onClick = { step = PasteStep.Confirm(s.draft.copy(id = s.saved.id)) }) { Text("Replace") } },
            dismissButton = { TextButton(onClick = { step = PasteStep.Confirm(s.draft) }) { Text("Save as new") } },
        )
        is PasteStep.Confirm -> {
            var saved by remember(s) { mutableStateOf<MealEntity?>(null) }
            MealDialog(
                if (s.draft.id == 0L) "Add from Claude" else "Replace from Claude",
                s.draft,
                detailed = detailed,
                // The editor closes itself after a good save; then it's on to servings.
                onDismiss = { saved?.let(onSaved) ?: onDismiss() },
                onSave = { meal ->
                    val (r, m) = save(meal)
                    saved = m
                    r
                },
            )
        }
    }
}
