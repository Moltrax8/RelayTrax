package com.moltrax.relaytrax.domain

/**
 * Associated data bound to one encrypted field.
 *
 * The cipher implementation authenticates [alias], [table] and [rowId] together, so a
 * ciphertext cannot be moved to another row or table without failing authentication.
 */
data class FieldAad(
    val alias: String,
    val table: String,
    val rowId: String,
) {
    init {
        Validation.requireBounded(alias, 1, 64, "alias")
        Validation.requireBounded(table, 1, 64, "table")
        Validation.requireBounded(rowId, 1, 128, "rowId")
    }
}
