package com.example.idatawebview

/** Foreground Activity-only diagnostic gate; no event storage or network access. */
internal object KeyDiagnostic {
    @Volatile var active = false
}
