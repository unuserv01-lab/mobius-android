package com.mobius.ui

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression test for the 26 Nov 2026 ART VerifyError (P0, hotfix-1):
 * a flat MobiusStrings with 282 constructor parameters made ART reject
 * the class at runtime (VerifyError in <clinit> — "expected 27 argument
 * registers"), crashing the app 100% at launch. The fix split it into
 * nested data classes (22 groups + MobiusStrings itself); this test FAILS
 * HARD at build time if any constructor in this file ever grows past [MAX_CONSTRUCTOR_PARAMS]
 * again, so the 26th parameter is caught before it reaches a device.
 *
 * Run: `./gradlew testDebugUnitTest --tests "com.mobius.ui.MobiusStringsParamCountTest"`
 *
 * How it works: plain Java reflection, no kotlin-reflect, no Robolectric,
 * no Android calls — the nested groups are discovered from MobiusStrings'
 * own declared fields, so a future group is checked without touching
 * this test. Only non-synthetic constructors count (Kotlin generates a
 * synthetic one when a class has default arguments; that is not the
 * constructor ART verifies at load).
 */
class MobiusStringsParamCountTest {

    @Test
    fun `no MobiusStrings constructor exceeds 25 parameters`() {
        val violations = mutableListOf<String>()
        val checked = mutableListOf<String>()

        fun check(clazz: Class<*>) {
            val maxParams = clazz.declaredConstructors
                .filter { !it.isSynthetic }
                .maxOfOrNull { it.parameterCount } ?: 0
            checked += "${clazz.simpleName}=$maxParams"
            if (maxParams > MAX_CONSTRUCTOR_PARAMS) {
                violations += "${clazz.name}: $maxParams parameters (max $MAX_CONSTRUCTOR_PARAMS)"
            }
        }

        check(MobiusStrings::class.java)
        for (field in MobiusStrings::class.java.declaredFields) {
            // Skip the Compose compiler's `$stable` int field (a primitive has
            // no constructors) and any future array fields — only the 23
            // nested string-group classes are checked here.
            if (!field.isSynthetic && !field.type.isPrimitive && !field.type.isArray) {
                check(field.type)
            }
        }

        // Printed in the test report so the current headroom is visible
        // without re-counting by hand.
        println("MobiusStrings constructor params: ${checked.sorted().joinToString(", ")}")

        assertTrue(
            "ART VerifyError risk: these MobiusStrings constructors exceed " +
                "$MAX_CONSTRUCTOR_PARAMS parameters — split the group before it grows:\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    companion object {
        /** ART rejects constructors above this many parameters at runtime. */
        const val MAX_CONSTRUCTOR_PARAMS = 25
    }
}
