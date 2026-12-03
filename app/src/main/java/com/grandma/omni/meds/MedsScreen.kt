package com.grandma.omni.meds

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.grandma.omni.R
import com.grandma.omni.ui.BigButton
import com.grandma.omni.ui.OmniScaffold

/** Minimum height of every touch target on this screen (elderly user). */
private val MIN_TOUCH = 64.dp

/**
 * Meds list: tap a medicine to add it (with quantity) to the monthly prescription request,
 * then copy / send the generated message to the doctor.
 *
 * State is plain remember/mutableStateOf; after every change we re-read from the repository,
 * which is the single source of truth (SharedPreferences).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MedsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val defaultIntro = stringResource(R.string.meds_default_intro)
    val repo = remember { CountListRepository(context, CountLists.MEDS, defaultIntro = defaultIntro) }

    var meds by remember { mutableStateOf(repo.getItems()) }
    var intro by remember { mutableStateOf(repo.getIntro()) }
    var closing by remember { mutableStateOf(repo.getClosing()) }
    var newName by rememberSaveable { mutableStateOf("") }
    var editMode by rememberSaveable { mutableStateOf(false) }
    var toDelete by remember { mutableStateOf<CountItem?>(null) }
    var toRename by remember { mutableStateOf<CountItem?>(null) }
    var confirmReset by remember { mutableStateOf(false) }

    // The editable message: regenerated whenever list / quantities / intro / closing change.
    // Manual tweaks live only until the next regeneration (they are not persisted).
    val generated = MessageBuilder.build(intro, meds, closing)
    var message by remember(generated) { mutableStateOf(generated) }

    val anySelected = meds.any { it.quantity > 0 }

    fun reload() {
        meds = repo.getItems()
    }

    fun addNewMed() {
        val name = CountListLogic.normalizeName(newName)
        when (repo.add(name)) {
            EditStatus.OK -> {
                newName = ""
                reload()
                showToast(context, context.getString(R.string.meds_added, name))
            }
            EditStatus.BLANK -> showToast(context, context.getString(R.string.meds_add_blank))
            EditStatus.DUPLICATE -> showToast(context, context.getString(R.string.meds_add_duplicate, name))
            EditStatus.NOT_FOUND -> Unit
        }
    }

    fun copyMessage() {
        if (message.isBlank()) {
            showToast(context, context.getString(R.string.meds_message_empty))
            return
        }
        clipboard.setText(AnnotatedString(message))
        showToast(context, context.getString(R.string.meds_copied))
    }

    fun sendMessage() {
        if (message.isBlank()) {
            showToast(context, context.getString(R.string.meds_message_empty))
            return
        }
        shareText(context, message)
    }

    OmniScaffold(title = stringResource(R.string.meds_title), onBack = onBack) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding)
                .imePadding(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // ---- hints ----------------------------------------------------------------
            if (meds.isEmpty()) {
                item(key = "hint_empty") {
                    HintCard(stringResource(R.string.meds_empty_hint))
                }
            } else if (!anySelected) {
                item(key = "hint_none_selected") {
                    HintCard(stringResource(R.string.meds_none_selected_hint))
                }
            }

            // ---- one card per med -------------------------------------------------------
            itemsIndexed(items = meds, key = { _, med -> med.id }) { index, med ->
                MedCard(
                    item = med,
                    editMode = editMode,
                    canMoveUp = index > 0,
                    canMoveDown = index < meds.size - 1,
                    onIncrement = {
                        repo.increment(med.id)
                        reload()
                    },
                    onDecrement = {
                        repo.decrement(med.id)
                        reload()
                    },
                    onMoveUp = {
                        repo.moveUp(med.id)
                        reload()
                    },
                    onMoveDown = {
                        repo.moveDown(med.id)
                        reload()
                    },
                    onRename = { toRename = med },
                    onDelete = { toDelete = med },
                )
            }

            // ---- add a med --------------------------------------------------------------
            item(key = "add") {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.meds_add_label)) },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyLarge,
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.Sentences,
                            imeAction = ImeAction.Done,
                        ),
                        keyboardActions = KeyboardActions(onDone = { addNewMed() }),
                    )
                    BigButton(
                        text = stringResource(R.string.meds_add_button),
                        onClick = { addNewMed() },
                        modifier = Modifier.fillMaxWidth(),
                        icon = Icons.Filled.Add,
                    )
                }
            }

            // ---- edit-mode toggle (off by default so nothing is deleted by accident) ----
            if (meds.isNotEmpty()) {
                item(key = "edit_toggle") {
                    if (editMode) {
                        BigButton(
                            text = stringResource(R.string.meds_edit_done),
                            onClick = { editMode = false },
                            modifier = Modifier.fillMaxWidth(),
                            icon = Icons.Filled.Check,
                        )
                    } else {
                        BigOutlinedButton(
                            text = stringResource(R.string.meds_edit_list),
                            onClick = { editMode = true },
                            modifier = Modifier.fillMaxWidth(),
                            icon = Icons.Filled.Edit,
                        )
                    }
                }
            }

            // ---- message to the doctor --------------------------------------------------
            item(key = "divider") {
                HorizontalDivider(thickness = 2.dp, modifier = Modifier.padding(vertical = 8.dp))
            }
            item(key = "message_header") {
                Text(
                    text = stringResource(R.string.meds_message_section),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                )
            }
            item(key = "intro") {
                OutlinedTextField(
                    value = intro,
                    onValueChange = {
                        intro = it
                        repo.setIntro(it)
                    },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.meds_intro_label)) },
                    textStyle = MaterialTheme.typography.bodyLarge,
                    minLines = 2,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                )
            }
            item(key = "closing") {
                OutlinedTextField(
                    value = closing,
                    onValueChange = {
                        closing = it
                        repo.setClosing(it)
                    },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.meds_closing_label)) },
                    textStyle = MaterialTheme.typography.bodyLarge,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                )
            }
            if (meds.isNotEmpty() && !anySelected) {
                item(key = "message_hint") {
                    HintCard(stringResource(R.string.meds_none_selected_hint))
                }
            }
            item(key = "message") {
                OutlinedTextField(
                    value = message,
                    onValueChange = { message = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.meds_message_label)) },
                    textStyle = MaterialTheme.typography.bodyLarge,
                    minLines = 5,
                )
            }
            item(key = "copy") {
                BigButton(
                    text = stringResource(R.string.meds_copy),
                    onClick = { copyMessage() },
                    modifier = Modifier.fillMaxWidth(),
                    // material-icons-core has no "copy" icon; text only.
                )
            }
            item(key = "send") {
                BigButton(
                    text = stringResource(R.string.meds_send),
                    onClick = { sendMessage() },
                    modifier = Modifier.fillMaxWidth(),
                    icon = Icons.Filled.Share,
                )
            }
            if (anySelected) {
                item(key = "reset") {
                    BigOutlinedButton(
                        text = stringResource(R.string.meds_reset),
                        onClick = { confirmReset = true },
                        modifier = Modifier.fillMaxWidth(),
                        icon = Icons.Filled.Refresh,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }

    // ---- dialogs --------------------------------------------------------------------------
    toDelete?.let { med ->
        ConfirmDialog(
            title = stringResource(R.string.meds_delete_title),
            message = stringResource(R.string.meds_delete_message, med.name),
            confirmText = stringResource(R.string.meds_delete),
            confirmIcon = Icons.Filled.Delete,
            onConfirm = {
                repo.remove(med.id)
                reload()
                toDelete = null
            },
            onDismiss = { toDelete = null },
        )
    }

    toRename?.let { med ->
        RenameDialog(
            initialName = med.name,
            onConfirm = { typed ->
                when (repo.rename(med.id, typed)) {
                    EditStatus.OK, EditStatus.NOT_FOUND -> {
                        reload()
                        toRename = null
                    }
                    EditStatus.BLANK -> showToast(context, context.getString(R.string.meds_name_blank))
                    EditStatus.DUPLICATE -> showToast(
                        context,
                        context.getString(R.string.meds_add_duplicate, CountListLogic.normalizeName(typed)),
                    )
                }
            },
            onDismiss = { toRename = null },
        )
    }

    if (confirmReset) {
        ConfirmDialog(
            title = stringResource(R.string.meds_reset_title),
            message = stringResource(R.string.meds_reset_message),
            confirmText = stringResource(R.string.meds_reset_confirm),
            confirmIcon = Icons.Filled.Refresh,
            onConfirm = {
                repo.resetQuantities()
                reload()
                confirmReset = false
            },
            onDismiss = { confirmReset = false },
        )
    }
}

// =========================================================================================
// Pieces
// =========================================================================================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MedCard(
    item: CountItem,
    editMode: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onIncrement: () -> Unit,
    onDecrement: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    val selected = item.quantity > 0
    val scheme = MaterialTheme.colorScheme

    // Tapping anywhere on the card (name included) adds one.
    // Note: no disabled buttons inside the card, otherwise a tap on them would fall
    // through to the card and increment.
    Card(
        onClick = onIncrement,
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) scheme.primaryContainer else scheme.surfaceVariant,
            contentColor = if (selected) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
        ),
        border = if (selected) BorderStroke(3.dp, scheme.primary) else BorderStroke(1.dp, scheme.outline),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = item.name,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                QuantityButton(
                    symbol = "−", // minus sign
                    description = stringResource(R.string.meds_decrease),
                    onClick = onDecrement,
                )
                Text(
                    text = item.quantity.toString(),
                    style = MaterialTheme.typography.headlineLarge,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.widthIn(min = 56.dp),
                )
                QuantityButton(
                    symbol = "+",
                    description = stringResource(R.string.meds_increase),
                    onClick = onIncrement,
                )
                if (selected) {
                    Icon(
                        imageVector = Icons.Filled.CheckCircle,
                        contentDescription = stringResource(R.string.meds_selected_badge),
                        tint = scheme.primary,
                        modifier = Modifier.size(36.dp),
                    )
                }
            }

            if (editMode) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (canMoveUp) {
                        BigOutlinedButton(
                            text = stringResource(R.string.meds_move_up),
                            onClick = onMoveUp,
                            modifier = Modifier.weight(1f),
                            icon = Icons.Filled.KeyboardArrowUp,
                        )
                    } else {
                        Spacer(Modifier.weight(1f))
                    }
                    if (canMoveDown) {
                        BigOutlinedButton(
                            text = stringResource(R.string.meds_move_down),
                            onClick = onMoveDown,
                            modifier = Modifier.weight(1f),
                            icon = Icons.Filled.KeyboardArrowDown,
                        )
                    } else {
                        Spacer(Modifier.weight(1f))
                    }
                }
                BigOutlinedButton(
                    text = stringResource(R.string.meds_rename),
                    onClick = onRename,
                    modifier = Modifier.fillMaxWidth(),
                    icon = Icons.Filled.Edit,
                )
                BigOutlinedButton(
                    text = stringResource(R.string.meds_delete),
                    onClick = onDelete,
                    modifier = Modifier.fillMaxWidth(),
                    icon = Icons.Filled.Delete,
                    color = scheme.error,
                )
            }
        }
    }
}

@Composable
private fun QuantityButton(symbol: String, description: String, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = Modifier
            .size(72.dp)
            .semantics { contentDescription = description },
        shape = MaterialTheme.shapes.medium,
        contentPadding = PaddingValues(0.dp),
    ) {
        Text(
            text = symbol,
            style = MaterialTheme.typography.headlineLarge,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun BigOutlinedButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    color: Color = Color.Unspecified,
) {
    val tint = if (color == Color.Unspecified) MaterialTheme.colorScheme.primary else color
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.heightIn(min = MIN_TOUCH),
        border = BorderStroke(2.dp, tint),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = tint),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
    ) {
        if (icon != null) {
            Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(28.dp))
            Spacer(Modifier.width(8.dp))
        }
        // Same text style as the shared BigButton.
        Text(text = text, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
    }
}

@Composable
private fun HintCard(text: String) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        ),
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Filled.Info,
                contentDescription = null,
                modifier = Modifier.size(32.dp),
            )
            Spacer(Modifier.width(12.dp))
            Text(text = text, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

@Composable
private fun ConfirmDialog(
    title: String,
    message: String,
    confirmText: String,
    confirmIcon: ImageVector,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = title) },
        text = { Text(text = message, style = MaterialTheme.typography.bodyLarge) },
        confirmButton = {
            BigButton(
                text = confirmText,
                onClick = onConfirm,
                icon = confirmIcon,
                containerColor = MaterialTheme.colorScheme.error,
            )
        },
        dismissButton = {
            BigOutlinedButton(text = stringResource(R.string.meds_cancel), onClick = onDismiss)
        },
    )
}

@Composable
private fun RenameDialog(
    initialName: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember(initialName) { mutableStateOf(initialName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(R.string.meds_rename_title)) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.meds_rename_label)) },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Sentences,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { onConfirm(name) }),
            )
        },
        confirmButton = {
            BigButton(
                text = stringResource(R.string.meds_save),
                onClick = { onConfirm(name) },
                icon = Icons.Filled.Check,
            )
        },
        dismissButton = {
            BigOutlinedButton(text = stringResource(R.string.meds_cancel), onClick = onDismiss)
        },
    )
}

// =========================================================================================
// Android helpers
// =========================================================================================

private fun showToast(context: Context, text: String) {
    Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
}

/** Opens the system share sheet (Viber, SMS, e-mail, …) with [text] as plain text. */
private fun shareText(context: Context, text: String) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }
    val chooser = Intent.createChooser(send, context.getString(R.string.meds_send_chooser))
    if (context !is Activity) chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(chooser)
    } catch (e: ActivityNotFoundException) {
        showToast(context, context.getString(R.string.meds_no_send_app))
    }
}
