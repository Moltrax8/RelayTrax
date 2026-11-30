package com.moltrax.relaytrax.data.repository

import com.moltrax.relaytrax.domain.Failure
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.Outcome

internal fun failure(kind: FailureKind, message: String): Outcome.Failure =
    Outcome.Failure(Failure(kind, message))
