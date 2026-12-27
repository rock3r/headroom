package dev.sebastiano.headroom.hub.server

import kotlin.time.Duration

/**
 * What is wrong with one field of a form, and how to put it right.
 *
 * @property waitSeconds how long the browser must wait before the next try, or null.
 */
internal class FieldProblem(val field: String, val text: String, val waitSeconds: Long? = null)

internal fun mustWait(field: String, text: String, left: Duration): FieldProblem =
    // Never too short: the next try would only start a longer wait.
    FieldProblem(field, text, left.inWholeSeconds + 1)

internal fun codeProblem(code: String, text: String): FieldProblem? =
    if (code.isBlank()) FieldProblem("code", text) else null

internal fun newPasswordProblem(password: String): FieldProblem? =
    if (password.length >= MIN_PASSWORD) null
    else FieldProblem("password", "Use at least $MIN_PASSWORD characters.")
