package com.shimejifree.app

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.toColorInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

object Palette {
    val bgCanvas = "#0A0C12".toColorInt()
    val cardSurface = "#141824".toColorInt()
    val cardBorder = "#252D40".toColorInt()
    val pillIdle = "#1D2436".toColorInt()
    val pillSelected = "#16332B".toColorInt()
    val accentMint = "#34D399".toColorInt()
    val accentMintInk = "#052E16".toColorInt()
    val accentAmber = "#FBBF24".toColorInt()
    val textPrimary = "#F8FAFC".toColorInt()
    val textSecondary = "#94A3B8".toColorInt()
    val textMuted = "#64748B".toColorInt()
    val divider = "#1E293B".toColorInt()
}

object ThemeUi {

    fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()

    fun createCardBackground(context: Context, radiusDp: Int = 20): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(context, radiusDp).toFloat()
            setColor(Palette.cardSurface)
            setStroke(dp(context, 1).coerceAtLeast(1), Palette.cardBorder)
        }
    }

    fun createPillDrawable(
        context: Context,
        fillColor: Int,
        strokeColor: Int = Palette.cardBorder,
        radiusDp: Int = 14,
        withRipple: Boolean = true
    ): android.graphics.drawable.Drawable {
        val base = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(context, radiusDp).toFloat()
            setColor(fillColor)
            setStroke(dp(context, 1).coerceAtLeast(1), strokeColor)
        }
        if (!withRipple) return base
        return RippleDrawable(ColorStateList.valueOf(Color.argb(44, 255, 255, 255)), base, null)
    }

    fun createSectionHeader(context: Context, title: String, iconRes: Int): LinearLayout {
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(
                ImageView(context).apply {
                    setImageDrawable(ContextCompat.getDrawable(context, iconRes))
                    imageTintList = ColorStateList.valueOf(Palette.accentMint)
                    layoutParams = LinearLayout.LayoutParams(dp(context, 18), dp(context, 18)).apply {
                        marginEnd = dp(context, 9)
                    }
                }
            )
            addView(
                TextView(context).apply {
                    text = title
                    textSize = 16.5f
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    setTextColor(Palette.textPrimary)
                }
            )
        }
    }

    fun createSliderBlock(
        context: Context,
        titleRes: Int,
        max: Int,
        initial: Int,
        defaultVal: Int,
        formatValue: (Int) -> String,
        onCommit: (Int) -> Unit,
        onReset: () -> Unit
    ): LinearLayout {
        val block = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(context, 8), 0, dp(context, 4))
        }

        val valueText = TextView(context).apply {
            text = formatValue(initial)
            textSize = 13f
            typeface = Typeface.MONOSPACE
            setTextColor(Palette.accentMint)
        }

        lateinit var seekBar: SeekBar

        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(
                TextView(context).apply {
                    setText(titleRes)
                    textSize = 14f
                    setTextColor(Palette.textPrimary)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
            )
            addView(valueText)
            addView(
                ImageButton(context).apply {
                    setImageResource(R.drawable.ic_reset)
                    background = createPillDrawable(context, Color.TRANSPARENT, Color.TRANSPARENT, 99)
                    contentDescription = context.getString(R.string.btn_reset_desc, context.getString(titleRes))
                    minimumWidth = dp(context, 48)
                    minimumHeight = dp(context, 48)
                    layoutParams = LinearLayout.LayoutParams(dp(context, 48), dp(context, 48))
                    setOnClickListener {
                        seekBar.progress = defaultVal
                        valueText.text = formatValue(defaultVal)
                        onCommit(defaultVal)
                        onReset()
                    }
                }
            )
        }

        seekBar = SeekBar(context).apply {
            this.max = max
            progress = initial.coerceIn(0, max)
            progressTintList = ColorStateList.valueOf(Palette.accentMint)
            thumbTintList = ColorStateList.valueOf(Palette.textPrimary)
            progressBackgroundTintList = ColorStateList.valueOf(Palette.cardBorder)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, value: Int, fromUser: Boolean) {
                    valueText.text = formatValue(value)
                }

                override fun onStartTrackingTouch(sb: SeekBar?) = Unit

                override fun onStopTrackingTouch(sb: SeekBar?) {
                    onCommit(sb?.progress ?: initial)
                }
            })
        }

        block.addView(headerRow)
        block.addView(seekBar)
        return block
    }

    fun createToggleRow(
        context: Context,
        titleRes: Int,
        subRes: Int,
        initialChecked: Boolean,
        onToggle: (Boolean) -> Unit
    ): LinearLayout {
        val wrapper = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }

        wrapper.addView(
            View(context).apply {
                setBackgroundColor(Palette.divider)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(context, 1).coerceAtLeast(1)
                ).apply { topMargin = dp(context, 6) }
            }
        )

        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(context, 56)
            setPadding(0, dp(context, 10), 0, dp(context, 6))
        }

        val textCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(context, 12)
            }
            addView(
                TextView(context).apply {
                    setText(titleRes)
                    textSize = 14f
                    setTextColor(Palette.textPrimary)
                }
            )
            addView(
                TextView(context).apply {
                    setText(subRes)
                    textSize = 12f
                    setTextColor(Palette.textSecondary)
                }
            )
        }

        val toggle = SwitchCompat(context).apply {
            isChecked = initialChecked
            thumbTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(Palette.accentMint, Palette.textSecondary)
            )
            trackTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(Palette.pillSelected, Palette.pillIdle)
            )
            setOnCheckedChangeListener { _, checked -> onToggle(checked) }
        }

        row.addView(textCol)
        row.addView(toggle)
        wrapper.addView(row)
        return wrapper
    }

    fun showOverlayPermissionDialog(
        context: Context,
        onOpenSettings: () -> Unit
    ) {
        AlertDialog.Builder(context, androidx.appcompat.R.style.Theme_AppCompat_Dialog_Alert)
            .setTitle(R.string.dialog_overlay_title)
            .setMessage(R.string.dialog_overlay_msg)
            .setPositiveButton(R.string.dialog_open_settings) { _, _ -> onOpenSettings() }
            .setNegativeButton(R.string.dialog_cancel, null)
            .show()
    }
}

class ToastBannerController(
    private val context: Context,
    private val scope: CoroutineScope,
    rootFrame: FrameLayout
) {
    private var dismissJob: Job? = null
    private val banner = TextView(context).apply {
        visibility = View.GONE
        textSize = 13.5f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setTextColor(Palette.textPrimary)
        background = ThemeUi.createPillDrawable(context, "#1E293B".toColorInt(), Palette.accentMint, 18, false)
        setPadding(ThemeUi.dp(context, 18), ThemeUi.dp(context, 12), ThemeUi.dp(context, 18), ThemeUi.dp(context, 12))
        elevation = ThemeUi.dp(context, 8).toFloat()
    }

    init {
        val lp = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        ).apply {
            bottomMargin = ThemeUi.dp(context, 28)
            marginStart = ThemeUi.dp(context, 20)
            marginEnd = ThemeUi.dp(context, 20)
        }
        rootFrame.addView(banner, lp)
    }

    fun show(resId: Int) = show(context.getString(resId))

    fun show(message: String) {
        dismissJob?.cancel()
        banner.text = message
        banner.alpha = 0f
        banner.visibility = View.VISIBLE
        banner.animate().alpha(1f).setDuration(160L).start()
        dismissJob = scope.launch {
            delay(2600L)
            banner.animate().alpha(0f).setDuration(180L).withEndAction {
                banner.visibility = View.GONE
            }.start()
        }
    }
}
