package com.mylibrary.core.domain.model

/**
 * Per-book / per-format reader overrides (PLAN Phase 1.6).
 *
 * A profile is a sparse patch over [ReaderSettings]: every field is nullable, and `null` means
 * "inherit". Scope resolution — most specific wins — is: the book's own profile, then its
 * format's profile, then the global settings. [scopeKey] encodes the scope: `book:<id>`,
 * `format:<BookFormat name>` or `global`.
 */
data class ReaderProfile(
    val id: Long = NO_ID,
    val scopeKey: String,
    val fontScale: Float? = null,
    val lineHeightScale: Float? = null,
    val marginScale: Float? = null,
    val paragraphSpacingScale: Float? = null,
    val firstLineIndent: Boolean? = null,
    val textAlign: TextAlignment? = null,
    val pageTurnEffect: PageTurnEffect? = null,
    val readingDirection: ReadingDirection? = null,
    val tapToTurnPages: Boolean? = null,
    val autoWarmth: Boolean? = null,
    /** Customisable gesture → action bindings, gesture name → action name. */
    val gestureBindings: Map<String, String> = emptyMap(),
) {
    /** Applies every non-null override over [settings]. Pure, so it is unit-testable without Room. */
    fun applyTo(settings: ReaderSettings): ReaderSettings = settings.copy(
        fontScale = fontScale ?: settings.fontScale,
        lineHeightScale = lineHeightScale ?: settings.lineHeightScale,
        marginScale = marginScale ?: settings.marginScale,
        paragraphSpacingScale = paragraphSpacingScale ?: settings.paragraphSpacingScale,
        firstLineIndent = firstLineIndent ?: settings.firstLineIndent,
        textAlign = textAlign ?: settings.textAlign,
        pageTurnEffect = pageTurnEffect ?: settings.pageTurnEffect,
        readingDirection = readingDirection ?: settings.readingDirection,
        tapToTurnPages = tapToTurnPages ?: settings.tapToTurnPages,
        autoWarmth = autoWarmth ?: settings.autoWarmth,
    )

    companion object {
        const val NO_ID: Long = 0L

        fun bookScope(bookId: Long): String = "book:$bookId"
        fun formatScope(format: BookFormat): String = "format:${format.name}"
        const val GLOBAL_SCOPE = "global"
    }
}

/** A tappable/swipable region of the reader surface. */
enum class ReaderGesture { TAP_START_EDGE, TAP_END_EDGE, TAP_CENTER, SWIPE_START, SWIPE_END, DOUBLE_TAP, LONG_PRESS }

/** What the reader can be told to do when a [ReaderGesture] lands. */
enum class ReaderGestureAction { NEXT_PAGE, PREVIOUS_PAGE, TOGGLE_TOOLBAR, BUBBLE_ZOOM, ZOOM, LONG_PRESS_MENU, NONE }

/**
 * Resolves gesture bindings with an explicit priority order.
 *
 * The priority rule that matters (PLAN Phase 1.6): the bubble-zoom double-tap on image documents
 * is *protected* — a custom binding may not silently steal it, because discovering that your
 * manga zoom vanished into a user binding is how a reader gets turned off customisation. A user
 * binding for [ReaderGesture.DOUBLE_TAP] is honoured only when bubble zoom is off.
 */
object GestureBindings {

    /** The shipped defaults, in the reader's reading direction (start edge = previous, RTL-safe). */
    val defaults: Map<ReaderGesture, ReaderGestureAction> = mapOf(
        ReaderGesture.TAP_START_EDGE to ReaderGestureAction.PREVIOUS_PAGE,
        ReaderGesture.TAP_END_EDGE to ReaderGestureAction.NEXT_PAGE,
        ReaderGesture.TAP_CENTER to ReaderGestureAction.TOGGLE_TOOLBAR,
        ReaderGesture.SWIPE_START to ReaderGestureAction.PREVIOUS_PAGE,
        ReaderGesture.SWIPE_END to ReaderGestureAction.NEXT_PAGE,
        ReaderGesture.DOUBLE_TAP to ReaderGestureAction.BUBBLE_ZOOM,
        ReaderGesture.LONG_PRESS to ReaderGestureAction.LONG_PRESS_MENU,
    )

    fun resolve(
        gesture: ReaderGesture,
        userBindings: Map<String, String>,
        bubbleZoomEnabled: Boolean,
    ): ReaderGestureAction {
        if (gesture == ReaderGesture.DOUBLE_TAP && bubbleZoomEnabled) {
            return ReaderGestureAction.BUBBLE_ZOOM
        }
        val userAction = userBindings[gesture.name]
            ?.let { name -> ReaderGestureAction.entries.firstOrNull { it.name == name } }
        return userAction ?: defaults[gesture] ?: ReaderGestureAction.NONE
    }
}
