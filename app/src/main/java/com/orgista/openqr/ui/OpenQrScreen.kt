package com.orgista.openqr.ui

import android.provider.Settings
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.Layout
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.orgista.openqr.selection.ChipForm
import com.orgista.openqr.selection.ChipKind
import com.orgista.openqr.selection.CodeChip
import com.orgista.openqr.selection.DecodedQr
import com.orgista.openqr.selection.ViewBox
import com.orgista.openqr.selection.codeHitAreas
import com.orgista.openqr.selection.placeChips
import com.orgista.openqr.PrimaryAction
import com.orgista.openqr.R
import com.orgista.openqr.ScanUiState
import com.orgista.openqr.StatusKind
import com.orgista.openqr.content
import kotlin.math.roundToInt
import metavrx.uiset.compose.Icon
import metavrx.uiset.compose.Surface
import metavrx.uiset.compose.SurfaceColors
import metavrx.uiset.compose.Text
import metavrx.uiset.compose.UiSetAnchor
import metavrx.uiset.compose.anchor
import metavrx.uiset.compose.button.ButtonStyle
import metavrx.uiset.compose.button.IconButton
import metavrx.uiset.compose.button.LabelButton
import metavrx.uiset.compose.control.Switch
import metavrx.uiset.compose.theme.LocalContentColors
import metavrx.uiset.compose.theme.UiSetTheme
import metavrx.uiset.compose.theme.icons.Icons
import metavrx.uiset.compose.tooltip.Tooltip
import metavrx.uiset.compose.tooltip.TooltipPlacement

private val ScreenPadding = 24.dp
private val SectionSpacing = 16.dp
private val ExpandedMinWidth = 600.dp
private val BracketStroke = 3.dp
private val BracketArm = 28.dp
private val BracketInset = 20.dp
private val ScanLineHeight = 2.dp
private val StatusIconSize = 48.dp
// Horizon OS: every target at least 48dp, the main control of a screen at least 60dp.
private val ActionRowMinHeight = 48.dp
private val PrimaryTargetMin = 60.dp
// Horizon panels can shrink to 360x225dp; past these widths the
// content stops growing and stays centered instead of stretching.
private val ViewfinderMaxSize = 480.dp
private val TextMaxWidth = 480.dp
private val PrimaryButtonMaxWidth = 360.dp
private const val SCAN_SWEEP_MS = 2000
private const val IDLE_BRACKET_ALPHA = 0.6f
private const val OUT_OF_VIEW_ALPHA = 0.6f

/** A listed code; [inView] is false while it lingers after leaving the camera. */
data class ScannedCode(val chip: CodeChip, val inView: Boolean)

@Composable
fun OpenQrScreen(
    state: ScanUiState,
    previewEnabled: Boolean,
    previewFrame: ImageBitmap?,
    onPrimaryAction: (PrimaryAction) -> Unit,
    onTogglePreview: () -> Unit,
    compact: Boolean,
    autoScan: Boolean,
    onAutoScanChange: (Boolean) -> Unit,
    onExpandChoices: () -> Unit,
    scanned: List<ScannedCode>,
    outlinedCodes: List<Pair<DecodedQr, CodeChip>>,
    onPickCode: (String) -> Unit,
    onToggleCompact: () -> Unit,
    compactAvailable: Boolean = true,
) {
    // The window itself is translucent, and the dark scheme's surface roles are
    // meant to sit on its background role, so the root paints `background`.
    val background = UiSetTheme.colorScheme.background
    // Above the layout branches so resizing the panel across a breakpoint keeps the list's scroll.
    val scannedScroll = rememberScrollState()
    Surface(
        modifier = Modifier.fillMaxSize(),
        colors = SurfaceColors(background.container, background.content),
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(if (compact) 8.dp else ScreenPadding),
        ) {
            val viewfinder = @Composable { modifier: Modifier ->
                Viewfinder(
                    state = state,
                    previewFrame = if (previewEnabled) previewFrame else null,
                    modifier = modifier,
                    outlinedCodes = outlinedCodes,
                    onPickCode = onPickCode,
                )
            }
            val details = @Composable {
                if (state == ScanUiState.Scanning && scanned.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.status_scanned),
                        style = UiSetTheme.typography.headline,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(8.dp))
                    ScannedCodes(scanned, scannedScroll, onPickCode)
                } else {
                    StateText(state)
                }
                Spacer(Modifier.height(8.dp))
                Actions(
                    state = state,
                    autoScan = autoScan,
                    onAutoScanChange = onAutoScanChange,
                    previewEnabled = previewEnabled,
                    onPrimaryAction = onPrimaryAction,
                    onTogglePreview = onTogglePreview,
                    compact = compact,
                    onToggleCompact = onToggleCompact,
                    compactAvailable = compactAvailable,
                )
            }

            if (compact && state.content().showsAutoScan) {
                CompactScanner(state, scanned.map { it.chip }, autoScan, onAutoScanChange, onPickCode,
                    onPrimaryAction, onExpandChoices, Modifier.align(Alignment.Center))
            } else if (compact) {
                CompactStatus(state, onPrimaryAction, onExpandChoices, Modifier.align(Alignment.Center))
            } else if (maxHeight < 300.dp) {
                // +N can leave compact before the user enlarges the panel.
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally) { details() }
            } else if (maxWidth >= ExpandedMinWidth) {
                Row(
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(SectionSpacing * 2),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        contentAlignment = Alignment.Center,
                    ) {
                        viewfinder(Modifier.widthIn(max = ViewfinderMaxSize).aspectRatio(1f))
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        details()
                    }
                }
            } else {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    // Square, as wide as the panel, but never taller than what is
                    // left once the text and actions below have been measured.
                    Box(
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .fillMaxWidth(),
                        contentAlignment = Alignment.Center,
                    ) {
                        viewfinder(Modifier.widthIn(max = ViewfinderMaxSize).aspectRatio(1f))
                    }
                    Spacer(Modifier.height(SectionSpacing))
                    details()
                }
            }
        }
    }
}

/**
 * Icons only, like a camera app's controls: the label is the tooltip and the
 * accessibility name. At 360dp: 344dp content holds six 48dp targets with 4dp gaps.
 */
@Composable
private fun CompactScanner(
    state: ScanUiState,
    chips: List<CodeChip>,
    autoScan: Boolean,
    onAutoScanChange: (Boolean) -> Unit,
    onPickCode: (String) -> Unit,
    onAction: (PrimaryAction) -> Unit,
    onExpand: () -> Unit,
    modifier: Modifier,
) {
    val scanning = state == ScanUiState.Scanning
    val colors = UiSetTheme.colorScheme
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        val status = stringResource(when {
            scanning -> R.string.compact_scanning
            state == ScanUiState.Paused -> R.string.status_paused
            else -> R.string.status_ready
        })
        val expand = stringResource(R.string.compact_expand)
        CompactIcon(Icons.Regular.FullScreen, "$status. $expand", onExpand) {
            // Scanning state: a dot on the expand button, green while the camera runs.
            Box(Modifier.align(Alignment.TopEnd).padding(6.dp).size(8.dp).background(
                if (scanning) colors.positive.content else colors.outline, CircleShape))
        }
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally)) {
            chips.take(3).forEach { chip ->
                // Keyed by code: a press or focus never moves to the next code when one drops out.
                key(chip.raw) {
                    CompactIcon(chip.kind.icon(), chip.label, { onPickCode(chip.raw) }, enabled = chip.enabled)
                }
            }
            if (chips.size > 3) {
                CompactIcon(null, stringResource(R.string.compact_more_description, chips.size), onExpand,
                    text = stringResource(R.string.compact_more, chips.size - 3))
            }
        }
        if (state == ScanUiState.Paused) {
            CompactIcon(Icons.Regular.Play, stringResource(R.string.action_resume), { onAction(PrimaryAction.Resume) })
        } else {
            CompactIcon(if (autoScan) Icons.Regular.Stop else Icons.Regular.Play,
                stringResource(if (autoScan) R.string.action_stop else R.string.compact_scan),
                { onAutoScanChange(!autoScan) })
        }
    }
}

/** Results in the pill: one line naming what happened, and the next step. */
@Composable
private fun CompactStatus(
    state: ScanUiState,
    onAction: (PrimaryAction) -> Unit,
    onExpand: () -> Unit,
    modifier: Modifier,
) {
    val content = state.content()
    val colors = UiSetTheme.colorScheme
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        CompactIcon(Icons.Regular.FullScreen, stringResource(R.string.compact_expand), onExpand)
        content.status?.let { status ->
            Icon(imageVector = status.icon(), contentDescription = null, tint = status.tint())
        }
        val title = content.titleArg?.let { stringResource(content.titleRes, it) } ?: stringResource(content.titleRes)
        Text(title, style = UiSetTheme.typography.body, maxLines = 1, overflow = TextOverflow.Ellipsis,
            color = colors.surfaceVariant.content.primary, modifier = Modifier.weight(1f))
        content.primaryAction?.let { action ->
            LabelButton(
                label = stringResource(action.labelRes),
                onClick = { onAction(action) },
                style = if (action.prominent) ButtonStyle.Primary else ButtonStyle.Secondary,
            )
        }
    }
}

@Composable
private fun StatusKind.icon(): ImageVector = when (this) {
    StatusKind.Positive -> Icons.Regular.CheckCircle
    StatusKind.Negative -> Icons.Regular.ErrorCircle
    StatusKind.Warning -> Icons.Regular.Warning
}

@Composable
private fun StatusKind.tint(): Color = when (this) {
    StatusKind.Positive -> UiSetTheme.colorScheme.positive.content
    StatusKind.Negative -> UiSetTheme.colorScheme.negative.content
    StatusKind.Warning -> UiSetTheme.colorScheme.warning.content
}

@Composable
private fun ChipKind.icon(): ImageVector = when (this) {
    ChipKind.Web -> Icons.Regular.Internet
    ChipKind.YouTube -> Icons.Regular.PlayCircle
    ChipKind.Store -> Icons.Regular.Store
    ChipKind.App -> Icons.Regular.Apps
    ChipKind.Wifi -> Icons.Regular.WifiOn
    ChipKind.Bluetooth -> Icons.Regular.Bluetooth
    ChipKind.Unsupported -> Icons.Regular.Error
}

/** A 48dp icon target; hover or focus shows its name, as Horizon OS controls do. */
@Composable
private fun CompactIcon(
    icon: ImageVector?,
    description: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    text: String? = null,
    overlay: (@Composable BoxScope.() -> Unit)? = null,
) {
    val interactions = remember { MutableInteractionSource() }
    val hovered by interactions.collectIsHoveredAsState()
    val focused by interactions.collectIsFocusedAsState()
    val anchor = UiSetAnchor.rememberAnchor()
    val colors = UiSetTheme.colorScheme
    val tint = if (enabled) colors.surfaceVariant.content.primary else colors.disabledContent
    Box(Modifier.size(48.dp).anchor(anchor)
        .background(colors.surfaceVariant.container.brush, CircleShape)
        .border(if (hovered || focused) 3.dp else 1.dp,
            if (hovered || focused) colors.link else colors.outline, CircleShape)
        .hoverable(interactions, enabled)
        .clickable(interactionSource = interactions, indication = UiSetTheme.indication,
            enabled = enabled, role = Role.Button, onClick = onClick)
        .semantics { contentDescription = description },
        contentAlignment = Alignment.Center) {
        if (icon != null) Icon(imageVector = icon, contentDescription = null, tint = tint)
        if (text != null) Text(text, style = UiSetTheme.typography.body, color = tint, maxLines = 1)
        overlay?.invoke(this)
    }
    if (hovered || focused) Tooltip(title = description, anchor = anchor, placement = TooltipPlacement.Above)
}

@Composable
private fun Viewfinder(
    state: ScanUiState,
    previewFrame: ImageBitmap?,
    modifier: Modifier = Modifier,
    outlinedCodes: List<Pair<DecodedQr, CodeChip>>,
    onPickCode: (String) -> Unit,
) {
    val colors = UiSetTheme.colorScheme
    val scanning = state == ScanUiState.Scanning
    val accent = colors.progress.indicator
    val bracketColor = if (scanning) {
        accent
    } else {
        colors.surfaceVariant.content.primary.copy(alpha = IDLE_BRACKET_ALPHA)
    }

    Surface(
        modifier = modifier,
        colors = SurfaceColors(colors.surfaceVariant.container, colors.surfaceVariant.content),
        shape = UiSetTheme.shapes.dialog,
    ) {
        if (previewFrame != null) {
            Image(
                bitmap = previewFrame,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Canvas(modifier = Modifier.fillMaxSize()) { drawBrackets(bracketColor) }
        if (scanning) {
            ScanLine(color = accent)
        }
        // After the brackets and the line, so nothing is drawn across a button.
        if (previewFrame != null) {
            CodeOutlines(previewFrame.width, previewFrame.height, outlinedCodes, accent, onPickCode)
        }
        val status = state.content().status
        if (status != null) {
            Icon(
                imageVector = status.icon(),
                // The title right below names the state; the icon only reinforces it.
                contentDescription = null,
                tint = status.tint(),
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(StatusIconSize),
            )
        }
    }
}

/** First-seen order; a code that left view stays, dimmed, for a few seconds. */
@Composable
private fun ScannedCodes(codes: List<ScannedCode>, scrollState: ScrollState, onPickCode: (String) -> Unit) {
    Column(
        modifier = Modifier.widthIn(max = TextMaxWidth).fillMaxWidth().heightIn(max = 168.dp)
            .verticalScroll(scrollState),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val outOfView = stringResource(R.string.scanned_out_of_view)
        codes.forEach { (chip, inView) ->
            // Keyed by code: a press or focus never moves to the next code when one drops out.
            key(chip.raw) {
                val icon = chip.kind.icon()
                LabelButton(
                    label = chip.label,
                    enabled = chip.enabled,
                    onClick = { onPickCode(chip.raw) },
                    leadingIcon = { Icon(imageVector = icon, contentDescription = null) },
                    style = ButtonStyle.Secondary,
                    expanded = true,
                    modifier = Modifier.fillMaxWidth().heightIn(min = ActionRowMinHeight)
                        .alpha(if (inView) 1f else OUT_OF_VIEW_ALPHA)
                        .semantics {
                            contentDescription = chip.label
                            if (!inView) stateDescription = outOfView
                        },
                )
            }
        }
    }
}

/** Apply the same centre crop as Image, with coordinates already sensor-rotated. */
@Composable
private fun CodeOutlines(
    frameWidth: Int,
    frameHeight: Int,
    codes: List<Pair<DecodedQr, CodeChip>>,
    color: Color,
    onPickCode: (String) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val scale = maxOf(maxWidth.value / frameWidth, maxHeight.value / frameHeight)
        val imageWidth = frameWidth * scale
        val imageHeight = frameHeight * scale
        val cropX = (imageWidth - maxWidth.value) / 2f
        val cropY = (imageHeight - maxHeight.value) / 2f
        val boxed = codes.mapNotNull { (code, chip) ->
            val bounds = code.bounds ?: return@mapNotNull null
            val left = (bounds.left * imageWidth - cropX).coerceIn(0f, maxWidth.value)
            val top = (bounds.top * imageHeight - cropY).coerceIn(0f, maxHeight.value)
            val right = (bounds.right * imageWidth - cropX).coerceIn(0f, maxWidth.value)
            val bottom = (bounds.bottom * imageHeight - cropY).coerceIn(0f, maxHeight.value)
            if (right <= left || bottom <= top) null else Triple(code, chip, ViewBox(left, top, right, bottom))
        }
        // The visual border tracks the code. Its tap area is at least 48dp without growing
        // the outline or leaving the preview; codes too close for separate areas get none.
        val hitAreas = codeHitAreas(maxWidth.value, maxHeight.value, boxed.map { it.third }, ActionRowMinHeight.value)
        boxed.forEachIndexed { index, (code, chip, box) ->
            val interactions = remember(code.raw) { MutableInteractionSource() }
            val hovered by interactions.collectIsHoveredAsState()
            val focused by interactions.collectIsFocusedAsState()
            val highlighted = hovered || focused
            Box(Modifier.offset(box.left.dp, box.top.dp).size((box.right - box.left).dp, (box.bottom - box.top).dp)
                .border(if (highlighted) 4.dp else 2.dp,
                    if (highlighted) UiSetTheme.colorScheme.onMedia.content.primary else color))
            hitAreas[index]?.let { hit ->
                Box(Modifier.offset(hit.left.dp, hit.top.dp).size((hit.right - hit.left).dp, (hit.bottom - hit.top).dp)
                    .semantics { contentDescription = chip.label }
                    .hoverable(interactions, enabled = chip.enabled)
                    .clickable(interactionSource = interactions, indication = UiSetTheme.indication,
                        enabled = chip.enabled, role = Role.Button) { onPickCode(chip.raw) })
            }
        }
        CodeChips(boxed, hitAreas, onPickCode)
    }
}

/**
 * Like a phone camera: a small button on the code names where it goes. Each code has a
 * labelled button and an icon-only one; [placeChips] picks the form and the spot so that
 * no button covers another code or another button, and the layout places only that one.
 */
@Composable
private fun CodeChips(
    codes: List<Triple<DecodedQr, CodeChip, ViewBox>>,
    tapAreas: List<ViewBox?>,
    onPickCode: (String) -> Unit,
) {
    // UI Set: one Primary per surface. With several codes in view none is preferred.
    val style = if (codes.count { it.second.enabled } == 1) ButtonStyle.Primary else ButtonStyle.Secondary
    Layout(
        modifier = Modifier.fillMaxSize(),
        content = {
            codes.forEach { (code, chip, _) ->
                key(code.raw) {
                    Box {
                        if (chip.enabled) {
                            val icon = chip.kind.icon()
                            LabelButton(
                                label = chip.label,
                                onClick = { onPickCode(chip.raw) },
                                leadingIcon = { Icon(imageVector = icon, contentDescription = null) },
                                style = style,
                                modifier = Modifier.heightIn(
                                    min = if (style == ButtonStyle.Primary) PrimaryTargetMin else ActionRowMinHeight,
                                ),
                            )
                        }
                    }
                    Box {
                        if (chip.enabled) CompactIcon(chip.kind.icon(), chip.label, { onPickCode(chip.raw) })
                    }
                }
            }
        },
    ) { measurables, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        // Labels are measured at their natural width: one that does not fit is never
        // squeezed. Its name shows whole, or the icon is used and the list names it.
        val labels = codes.indices.map { measurables[2 * it].measure(Constraints()) }
        val icons = codes.indices.map { measurables[2 * it + 1].measure(loose) }
        val spots = placeChips(
            viewWidth = constraints.maxWidth.toFloat(),
            viewHeight = constraints.maxHeight.toFloat(),
            codes = codes.map { (_, _, box) ->
                ViewBox(box.left.dp.toPx(), box.top.dp.toPx(), box.right.dp.toPx(), box.bottom.dp.toPx())
            },
            labelSizes = codes.mapIndexed { index, (_, chip, _) ->
                if (chip.enabled) labels[index].width.toFloat() to labels[index].height.toFloat() else null
            },
            iconSize = ActionRowMinHeight.toPx(),
            gap = 4.dp.toPx(),
            tapAreas = tapAreas.map { area ->
                area?.let { ViewBox(it.left.dp.toPx(), it.top.dp.toPx(), it.right.dp.toPx(), it.bottom.dp.toPx()) }
            },
        )
        layout(constraints.maxWidth, constraints.maxHeight) {
            spots.forEachIndexed { index, spot ->
                when (spot.form) {
                    ChipForm.Label -> labels[index].place(spot.x.roundToInt(), spot.y.roundToInt())
                    ChipForm.Icon -> icons[index].place(spot.x.roundToInt(), spot.y.roundToInt())
                    ChipForm.None -> Unit
                }
            }
        }
    }
}

// A small view keeps its corners short, so they frame the picture instead of boxing it in.
private fun DrawScope.bracketInset(): Float = minOf(BracketInset.toPx(), size.minDimension * 0.09f)

private fun DrawScope.drawBrackets(color: Color) {
    val stroke = BracketStroke.toPx()
    val arm = minOf(BracketArm.toPx(), size.minDimension * 0.16f)
    val inset = bracketInset()
    val left = inset
    val top = inset
    val right = size.width - inset
    val bottom = size.height - inset

    fun corner(x: Float, y: Float, dx: Float, dy: Float) {
        drawLine(color, Offset(x, y), Offset(x + dx * arm, y), stroke, StrokeCap.Round)
        drawLine(color, Offset(x, y), Offset(x, y + dy * arm), stroke, StrokeCap.Round)
    }
    corner(left, top, 1f, 1f)
    corner(right, top, -1f, 1f)
    corner(left, bottom, 1f, -1f)
    corner(right, bottom, -1f, -1f)
}

@Composable
private fun ScanLine(color: Color) {
    val context = LocalContext.current
    val animationsOff = remember(context) {
        Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f,
        ) == 0f
    }

    // Kept as State and read only inside the draw lambda, so each frame
    // invalidates the draw pass instead of recomposing.
    val fraction: State<Float> = if (animationsOff) {
        remember { mutableFloatStateOf(0.5f) }
    } else {
        val transition = rememberInfiniteTransition(label = "scanLine")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(SCAN_SWEEP_MS, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "scanLineFraction",
        )
    }

    Canvas(modifier = Modifier.fillMaxSize()) {
        val inset = bracketInset()
        val travel = size.height - inset * 2
        val y = inset + travel * fraction.value
        drawLine(
            color = color,
            start = Offset(inset, y),
            end = Offset(size.width - inset, y),
            strokeWidth = ScanLineHeight.toPx(),
        )
    }
}

@Composable
private fun StateText(state: ScanUiState) {
    val content = state.content()
    // Horizon OS legibility floor is 14sp, so headline (20sp) and body (14sp) only.
    Column(
        modifier = Modifier
            .widthIn(max = TextMaxWidth)
            .fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val titleArg = content.titleArg
        if (titleArg == null) {
            Text(
                text = stringResource(content.titleRes),
                style = UiSetTheme.typography.headline,
                textAlign = TextAlign.Center,
            )
        } else {
            // A long site name arrives already shortened from the front, so its end shows.
            Text(
                text = stringResource(content.titleRes, titleArg),
                style = UiSetTheme.typography.headline,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        content.bodyRes?.let { bodyRes ->
            Text(
                text = stringResource(bodyRes),
                style = UiSetTheme.typography.body,
                color = LocalContentColors.current.secondary,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun Actions(
    state: ScanUiState,
    autoScan: Boolean,
    onAutoScanChange: (Boolean) -> Unit,
    previewEnabled: Boolean,
    onPrimaryAction: (PrimaryAction) -> Unit,
    onTogglePreview: () -> Unit,
    compact: Boolean,
    onToggleCompact: () -> Unit,
    compactAvailable: Boolean,
) {
    val content = state.content()
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = ActionRowMinHeight),
            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (content.showsAutoScan) AutoScanSwitch(autoScan, onAutoScanChange)
            if (compactAvailable) IconToggle(
                icon = if (compact) Icons.Regular.FullScreen else Icons.Regular.Minimize,
                description = stringResource(R.string.action_compact),
                stateDescription = stringResource(if (compact) R.string.compact_on else R.string.compact_off),
                onToggle = onToggleCompact,
            )
            if (content.showsPreviewToggle && !compact) {
                PreviewToggle(previewEnabled = previewEnabled, onToggle = onTogglePreview)
            }
            content.primaryAction?.let { action ->
                ActionButton(
                    action, onPrimaryAction,
                    Modifier.weight(1f, fill = false).widthIn(max = PrimaryButtonMaxWidth),
                )
            }
        }
        content.secondaryAction?.let { action ->
            ActionButton(action, onPrimaryAction, Modifier.widthIn(max = PrimaryButtonMaxWidth), secondary = true)
        }
        content.tertiaryAction?.let { action ->
            ActionButton(action, onPrimaryAction, Modifier.widthIn(max = PrimaryButtonMaxWidth), secondary = true)
        }
    }
}

@Composable
private fun ActionButton(
    action: PrimaryAction,
    onAction: (PrimaryAction) -> Unit,
    modifier: Modifier,
    secondary: Boolean = false,
) {
    val label = stringResource(action.labelRes)
    val primary = action.prominent && !secondary
    LabelButton(
        label = label,
        onClick = { onAction(action) },
        modifier = modifier.heightIn(min = if (primary) PrimaryTargetMin else ActionRowMinHeight)
            .semantics { contentDescription = label },
        style = if (primary) ButtonStyle.Primary else ButtonStyle.Secondary,
        expanded = true,
    )
}

/** The one scanning control: on means scan whenever this panel is visible. */
@Composable
private fun AutoScanSwitch(checked: Boolean, onChange: (Boolean) -> Unit) {
    val label = stringResource(R.string.auto_scan)
    val interactions = remember { MutableInteractionSource() }
    // The label and the switch are one target, as tall as a main control must be.
    Row(
        modifier = Modifier
            .heightIn(min = PrimaryTargetMin)
            .clip(CircleShape)
            .toggleable(
                value = checked,
                interactionSource = interactions,
                indication = UiSetTheme.indication,
                role = Role.Switch,
                onValueChange = onChange,
            )
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(label, style = UiSetTheme.typography.body)
        // The row takes the tap, so the switch is not a second stop for keyboards and screen readers.
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun PreviewToggle(previewEnabled: Boolean, onToggle: () -> Unit) {
    IconToggle(
        icon = if (previewEnabled) Icons.Regular.PasswordHidden else Icons.Regular.PasswordVisible,
        description = stringResource(if (previewEnabled) R.string.preview_hide else R.string.preview_show),
        stateDescription = null,
        onToggle = onToggle,
    )
}

@Composable
private fun IconToggle(icon: ImageVector, description: String, stateDescription: String?, onToggle: () -> Unit) {
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val focused by interactionSource.collectIsFocusedAsState()
    val anchor = UiSetAnchor.rememberAnchor()

    // One node for accessibility: the button's name and click, with the switch role and state.
    Box(modifier = Modifier.anchor(anchor).semantics(mergeDescendants = true) {
        if (stateDescription != null) {
            role = Role.Switch
            this.stateDescription = stateDescription
        }
    }) {
        IconButton(
            icon = { Icon(imageVector = icon, contentDescription = null) },
            onClick = onToggle,
            contentDescription = description,
            modifier = Modifier.sizeIn(minWidth = ActionRowMinHeight, minHeight = ActionRowMinHeight),
            style = ButtonStyle.Secondary,
            interactionSource = interactionSource,
        )
    }
    if (hovered || focused) {
        Tooltip(title = description, anchor = anchor, placement = TooltipPlacement.Above)
    }
}
