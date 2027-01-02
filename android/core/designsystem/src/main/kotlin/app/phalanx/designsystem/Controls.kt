package app.phalanx.designsystem

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SecureTextField as SecureTextFieldBase
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

private val buttonPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)

@Composable
private fun ButtonLabel(text: String, icon: ImageVector?) {
    if (icon != null) {
        Icon(icon, contentDescription = null, Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
    }
    Text(text, style = AppType.button, textAlign = TextAlign.Center)
}

@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
) = Button(
    onClick = onClick,
    modifier = modifier.fillMaxWidth().heightIn(min = 50.dp),
    enabled = enabled,
    shape = AppShapes.mainAction,
    contentPadding = buttonPadding,
    colors = ButtonDefaults.buttonColors(
        containerColor = AppColors.DeepBlue,
        contentColor = AppColors.White,
        disabledContainerColor = AppColors.LightGrey,
        disabledContentColor = AppColors.TextMuted,
    ),
) { ButtonLabel(text, icon) }

@Composable
fun SecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
) = OutlineButton(text, onClick, modifier, enabled, icon, AppColors.TextPrimary, AppColors.Outline)

@Composable
fun DestructiveButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) = OutlineButton(text, onClick, modifier, enabled, null, AppColors.TextPrimary, AppColors.Error)

@Composable
private fun OutlineButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    icon: ImageVector?,
    content: Color,
    border: Color,
) = OutlinedButton(
    onClick = onClick,
    modifier = modifier.fillMaxWidth().heightIn(min = 50.dp),
    enabled = enabled,
    shape = AppShapes.control,
    contentPadding = buttonPadding,
    border = BorderStroke(1.dp, if (enabled) border else AppColors.Divider),
    colors = ButtonDefaults.outlinedButtonColors(
        contentColor = content,
        disabledContentColor = AppColors.TextDisabled,
    ),
) { ButtonLabel(text, icon) }

/** Two buttons side by side, or stacked when large type would break their words. */
@Composable
fun ButtonPair(first: @Composable (Modifier) -> Unit, second: @Composable (Modifier) -> Unit) =
    if (LocalDensity.current.fontScale > 1.3f) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            first(Modifier)
            second(Modifier)
        }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            first(Modifier.weight(1f))
            second(Modifier.weight(1f))
        }
    }

@Composable
fun LinkButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) =
    TextButton(onClick, modifier.heightIn(min = 48.dp), shape = AppShapes.control) {
        Text(text, style = AppType.button, color = AppColors.IceBlue)
    }

@Composable
fun AppTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    support: String? = null,
    error: String? = null,
    unit: String? = null,
    technical: Boolean = false,
    enabled: Boolean = true,
    singleLine: Boolean = true,
    keyboardType: KeyboardType = KeyboardType.Text,
    /** Another way to fill it, at its end. */
    action: (@Composable () -> Unit)? = null,
) {
    val message = error ?: support
    val style: TextStyle = if (technical) AppType.amount else AppType.body
    TextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth(),
        enabled = enabled,
        textStyle = style,
        label = { Text(label) },
        supportingText = message?.let { { Text(it, style = AppType.secondary) } },
        isError = error != null,
        trailingIcon = if (error == null) action else ({ Icon(AppIcons.Warning, contentDescription = "Error") }),
        suffix = unit?.let { { Text(it, style = AppType.secondary) } },
        singleLine = singleLine,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        colors = fieldColors(),
    )
}

/** Fields are a line under the text, with no box around it. */
@Composable
private fun fieldColors() = TextFieldDefaults.colors(
    focusedContainerColor = Color.Transparent,
    unfocusedContainerColor = Color.Transparent,
    disabledContainerColor = Color.Transparent,
    errorContainerColor = Color.Transparent,
    focusedIndicatorColor = AppColors.ArcticBlue,
    unfocusedIndicatorColor = AppColors.TextMuted,
    disabledIndicatorColor = AppColors.Outline,
    focusedLabelColor = AppColors.IceBlue,
    unfocusedLabelColor = AppColors.TextSecondary,
    errorLabelColor = AppColors.TextPrimary,
    focusedSupportingTextColor = AppColors.TextSecondary,
    unfocusedSupportingTextColor = AppColors.TextSecondary,
    errorSupportingTextColor = AppColors.TextPrimary,
    disabledTextColor = AppColors.TextMuted,
    disabledLabelColor = AppColors.TextMuted,
    disabledSupportingTextColor = AppColors.TextSecondary,
)

/** For passphrases and credentials. The keyboard is told not to learn what's typed. */
@Composable
fun SecureTextField(
    state: TextFieldState,
    label: String,
    modifier: Modifier = Modifier,
    support: String? = null,
    enabled: Boolean = true,
) {
    var isVisible by remember { mutableStateOf(false) }
    SecureTextFieldBase(
        state = state,
        modifier = modifier.fillMaxWidth(),
        enabled = enabled,
        textStyle = AppType.amount,
        label = { Text(label) },
        supportingText = support?.let { { Text(it, style = AppType.secondary) } },
        trailingIcon = {
            IconButton({ isVisible = !isVisible }, enabled = enabled) {
                Icon(
                    if (isVisible) AppIcons.EyeOff else AppIcons.Eye,
                    contentDescription = if (isVisible) "Hide $label" else "Show $label",
                )
            }
        },
        textObfuscationMode = if (isVisible) TextObfuscationMode.Visible else TextObfuscationMode.Hidden,
        colors = fieldColors(),
    )
}

@Composable
fun ConfirmationDialog(
    title: String,
    text: String,
    confirm: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    dismiss: String = "Go back",
    isDestructive: Boolean = false,
) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(title, style = AppType.screenTitle) },
    text = { Text(text, style = AppType.body, color = AppColors.TextSecondary) },
    confirmButton = {
        TextButton(onConfirm) {
            Text(confirm, style = AppType.button, color = if (isDestructive) AppColors.Error else AppColors.IceBlue)
        }
    },
    dismissButton = {
        TextButton(onDismiss) { Text(dismiss, style = AppType.button, color = AppColors.TextPrimary) }
    },
    shape = AppShapes.dialog,
    containerColor = AppColors.Graphite,
)

/** Asks for one line of text, such as a label or name. */
@Composable
fun TextEntryDialog(
    title: String,
    label: String,
    initial: String,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
    allowEmpty: Boolean = false,
) {
    var text by remember { mutableStateOf(initial) }
    val canSave = allowEmpty || text.isNotBlank()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, style = AppType.screenTitle) },
        text = { AppTextField(text, { text = it }, label) },
        confirmButton = {
            TextButton({ onSave(text) }, enabled = canSave) { Text("Save", style = AppType.button) }
        },
        dismissButton = {
            TextButton(onDismiss) { Text("Cancel", style = AppType.button, color = AppColors.TextPrimary) }
        },
        shape = AppShapes.dialog,
        containerColor = AppColors.Graphite,
    )
}

/** A setting that is on or off, with its box at the far side. */
@Composable
fun ToggleRow(title: String, detail: String, checked: Boolean, onChange: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().toggleable(checked, role = Role.Checkbox, onValueChange = onChange).rowPadding(),
    verticalAlignment = Alignment.CenterVertically,
) {
    RowText(title, detail, Modifier.weight(1f))
    Spacer(Modifier.width(16.dp))
    Checkbox(checked, onCheckedChange = null)
}

@Composable
fun ChoiceRow(title: String, detail: String, selected: Boolean, onSelect: () -> Unit) = Row(
    Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = onSelect).rowPadding(),
    verticalAlignment = Alignment.CenterVertically,
) {
    RadioButton(selected, onClick = null)
    Spacer(Modifier.width(12.dp))
    RowText(title, detail, Modifier.weight(1f))
}

@Composable
fun CheckRow(
    title: String,
    detail: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    enabled: Boolean = true,
    /** Shows a person beside the box. */
    paymentCode: String? = null,
) = Row(
    Modifier.fillMaxWidth()
        .toggleable(checked, enabled = enabled, role = Role.Checkbox, onValueChange = onChange).rowPadding(),
    verticalAlignment = Alignment.CenterVertically,
) {
    Checkbox(checked, onCheckedChange = null, enabled = enabled)
    Spacer(Modifier.width(12.dp))
    if (paymentCode != null) {
        Pepehash(paymentCode, 40.dp)
        Spacer(Modifier.width(12.dp))
    }
    RowText(title, detail, Modifier.weight(1f))
}

/** A fee rate in sat/vB. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RateSlider(rate: Int, range: IntRange, description: String, onChange: (Int) -> Unit) = Column {
    val colors = SliderDefaults.colors(activeTrackColor = AppColors.ArcticBlue, inactiveTrackColor = AppColors.Outline)
    Text(description, style = AppType.body, color = AppColors.TextPrimary)
    val state = remember { SliderState(rate.toFloat(), trackRange = range.first.toFloat()..range.last.toFloat()) }
    SideEffect { state.value = rate.toFloat() }
    Slider(
        state = state,
        onValueChange = { onChange(it.roundToInt()) },
        modifier = Modifier.semantics {
            contentDescription = "Transaction priority"
            stateDescription = description
        },
        thumb = { Box(Modifier.size(20.dp).background(AppColors.ArcticBlue, CircleShape)) },
        track = {
            SliderDefaults.Track(it, Modifier.height(4.dp), colors = colors, drawStopIndicator = null, thumbTrackGapSize = 0.dp)
        },
    )
}

/** Nobody should agree to amounts that they can't see, so hidden balances come first. */
@Composable
fun AmountsGate(onShow: () -> Unit, content: @Composable () -> Unit) =
    if (LocalAmountDisplay.current.isHidden) PrimaryButton("Show amounts to continue", onShow, icon = AppIcons.Eye) else content()
