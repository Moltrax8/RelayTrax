package com.moltrax.relaytrax.data.db

import androidx.room.migration.Migration

/**
 * Explicit migrations only.
 *
 * P01 establishes schema version 1. A later schema change must add a migration here and a
 * fixture test; there is deliberately no destructive fallback.
 */
val MIGRATIONS: Array<Migration> = emptyArray()
