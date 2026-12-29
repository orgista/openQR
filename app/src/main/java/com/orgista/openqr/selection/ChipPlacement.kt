package com.orgista.openqr.selection

/** A rectangle in the camera view. All boxes of one call share a unit (dp or px). */
data class ViewBox(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    /** True when the two boxes come closer than [gap]. */
    fun crowds(other: ViewBox, gap: Float): Boolean =
        left < other.right + gap && other.left < right + gap &&
            top < other.bottom + gap && other.top < bottom + gap
}

/**
 * The tappable area of each code: its outline, grown to at least [minSize] a side where the
 * outline is smaller, and kept inside the view. Codes that sit so close that their areas
 * would overlap get none (null): a tap there could pick the wrong code, so those are picked
 * with their button or from the Scanned list.
 */
fun codeHitAreas(viewWidth: Float, viewHeight: Float, codes: List<ViewBox>, minSize: Float): List<ViewBox?> {
    val grown = codes.map { box ->
        val width = maxOf(minSize, box.right - box.left).coerceAtMost(viewWidth)
        val height = maxOf(minSize, box.bottom - box.top).coerceAtMost(viewHeight)
        val left = ((box.left + box.right - width) / 2f).coerceIn(0f, viewWidth - width)
        val top = ((box.top + box.bottom - height) / 2f).coerceIn(0f, viewHeight - height)
        ViewBox(left, top, left + width, top + height)
    }
    return grown.mapIndexed { index, area ->
        area.takeIf { grown.indices.none { other -> other != index && area.crowds(grown[other], 0f) } }
    }
}

enum class ChipForm { Label, Icon, None }

data class ChipSpot(val form: ChipForm, val x: Float = 0f, val y: Float = 0f)

/**
 * Where each code's button goes so that it never covers another code or another button.
 *
 * Codes are served in list order (first seen first). Each one tries its labelled button
 * under the code, then above it. If neither spot is free it falls back to the small icon
 * button: under, above, right, left, and last on the code's own lower corner. If nothing
 * is free the code gets no button; its outline stays tappable and the Scanned list names it.
 *
 * [labelSizes] holds width to height per code, or null for a code that gets no button
 * (a code that can't be opened still blocks the space it covers). [tapAreas] are the areas
 * from [codeHitAreas]: a button stays clear of another code's tap area too, so one spot
 * never answers for two different codes.
 */
fun placeChips(
    viewWidth: Float,
    viewHeight: Float,
    codes: List<ViewBox>,
    labelSizes: List<Pair<Float, Float>?>,
    iconSize: Float,
    gap: Float,
    tapAreas: List<ViewBox?> = emptyList(),
): List<ChipSpot> {
    val taken = mutableListOf<ViewBox>()
    return codes.mapIndexed { index, code ->
        val label = labelSizes.getOrNull(index) ?: return@mapIndexed ChipSpot(ChipForm.None)
        val others = codes.indices.filter { it != index }.flatMap { listOfNotNull(codes[it], tapAreas.getOrNull(it)) }

        fun free(box: ViewBox): Boolean =
            box.left >= 0f && box.top >= 0f && box.right <= viewWidth && box.bottom <= viewHeight &&
                others.none { box.crowds(it, gap) } && taken.none { box.crowds(it, gap) }

        val centreX = (code.left + code.right) / 2f
        val centreY = (code.top + code.bottom) / 2f
        fun column(width: Float) = (centreX - width / 2f).coerceIn(0f, maxOf(0f, viewWidth - width))
        fun row(height: Float) = (centreY - height / 2f).coerceIn(0f, maxOf(0f, viewHeight - height))
        fun under(width: Float, height: Float) = column(width).let { x ->
            ViewBox(x, code.bottom + gap, x + width, code.bottom + gap + height)
        }
        fun above(width: Float, height: Float) = column(width).let { x ->
            ViewBox(x, code.top - gap - height, x + width, code.top - gap)
        }

        listOf(under(label.first, label.second), above(label.first, label.second))
            .firstOrNull(::free)
            ?.let { box ->
                taken += box
                return@mapIndexed ChipSpot(ChipForm.Label, box.left, box.top)
            }

        val y = row(iconSize)
        listOf(
            under(iconSize, iconSize),
            above(iconSize, iconSize),
            ViewBox(code.right + gap, y, code.right + gap + iconSize, y + iconSize),
            ViewBox(code.left - gap - iconSize, y, code.left - gap, y + iconSize),
            ViewBox(code.right - iconSize, code.bottom - iconSize, code.right, code.bottom),
        ).firstOrNull(::free)?.let { box ->
            taken += box
            return@mapIndexed ChipSpot(ChipForm.Icon, box.left, box.top)
        }
        ChipSpot(ChipForm.None)
    }
}
