# Audiobookshelf Password Field Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Prevent keyboard autocomplete on the Audiobookshelf password field and add an accessible show/hide password control.

**Architecture:** Keep the behavior in `ConnectionScreen`, which already owns the password field presentation. Expose three small internal helpers for the password keyboard options, visual transformation, and action label so the behavior can be verified in the existing JVM test setup without changing credential storage or ViewModel state.

**Tech Stack:** Kotlin, Jetpack Compose Material 3, Compose text input APIs, JUnit 4, Gradle Android application module.

## Global Constraints

- Keep the password hidden by default.
- Set the password keyboard type and disable autocorrect/autocomplete behavior with `KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false)`.
- Use the existing Material icons dependency for the trailing visibility button.
- Keep the password controlled by the existing ViewModel; do not persist, log, or otherwise broaden password lifetime.
- Do not change connection/authentication behavior outside the connection form.

---

### Task 1: Define failing password-field behavior tests

**Files:**
- Create: `app/src/test/kotlin/com/omnitome/app/ui/connection/ConnectionScreenTest.kt`
- Test: `app/src/test/kotlin/com/omnitome/app/ui/connection/ConnectionScreenTest.kt`

**Interfaces:**
- Consumes the internal helper contracts that will be added to `ConnectionScreen.kt`:
  `connectionPasswordKeyboardOptions()`,
  `connectionPasswordVisualTransformation(passwordVisible: Boolean)`, and
  `connectionPasswordVisibilityDescription(passwordVisible: Boolean)`.
- Produces executable expectations for keyboard configuration, default masking/visible mode, and accessibility labels.

- [ ] **Step 1: Write the failing tests**

```kotlin
package com.omnitome.app.ui.connection

import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Test

class ConnectionScreenTest {
    @Test
    fun passwordKeyboardUsesPasswordTypeAndDisablesAutocorrect() {
        val options = connectionPasswordKeyboardOptions()

        assertEquals(KeyboardType.Password, options.keyboardType)
        assertEquals(false, options.autoCorrectEnabled)
    }

    @Test
    fun passwordIsMaskedByDefaultAndCanUsePlainTextWhenVisible() {
        val masked = connectionPasswordVisualTransformation(passwordVisible = false)
        val visible = connectionPasswordVisualTransformation(passwordVisible = true)

        assertFalse(masked === VisualTransformation.None)
        assertEquals(VisualTransformation.None, visible)
    }

    @Test
    fun visibilityActionLabelDescribesTheActionAvailable() {
        assertEquals("Show password", connectionPasswordVisibilityDescription(passwordVisible = false))
        assertEquals("Hide password", connectionPasswordVisibilityDescription(passwordVisible = true))
    }
}
```

- [ ] **Step 2: Run the focused test to verify it fails for the missing helpers**

Run: `./gradlew :app:testDebugUnitTest --tests 'com.omnitome.app.ui.connection.ConnectionScreenTest' --console=plain`

Expected: FAIL during test compilation because the three helper functions do not exist yet. This confirms the test is exercising the planned production behavior rather than passing against existing code.

### Task 2: Implement the password field behavior

**Files:**
- Modify: `app/src/main/kotlin/com/omnitome/app/ui/connection/ConnectionScreen.kt`

**Interfaces:**
- Consumes the existing controlled `password` value and `onPasswordChanged` callback.
- Produces a password field that uses password IME options, masks by default, and exposes an eye-button action with an accurate content description.

- [ ] **Step 1: Add the minimal helper implementations and imports**

Add imports for `IconButton`, `Icon`, `Icons.Outlined.Visibility`, `Icons.Outlined.VisibilityOff`, `KeyboardOptions`, `KeyboardType`, and `VisualTransformation`. Add:

```kotlin
internal fun connectionPasswordKeyboardOptions() = KeyboardOptions(
    keyboardType = KeyboardType.Password,
    autoCorrectEnabled = false,
)

internal fun connectionPasswordVisualTransformation(passwordVisible: Boolean): VisualTransformation =
    if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation()

internal fun connectionPasswordVisibilityDescription(passwordVisible: Boolean): String =
    if (passwordVisible) "Hide password" else "Show password"
```

- [ ] **Step 2: Add local visibility state to `ConnectionScreen`**

Inside `ConnectionScreen`, initialize `var passwordVisible by rememberSaveable { mutableStateOf(false) }`. This state is UI-only, starts masked, and survives ordinary recomposition/configuration state restoration without entering the ViewModel.

- [ ] **Step 3: Wire the password field to the helpers and trailing icon**

Update the password `OutlinedTextField` as follows:

```kotlin
OutlinedTextField(
    value = password,
    onValueChange = onPasswordChanged,
    label = { Text("Password") },
    visualTransformation = connectionPasswordVisualTransformation(passwordVisible),
    keyboardOptions = connectionPasswordKeyboardOptions(),
    trailingIcon = {
        IconButton(onClick = { passwordVisible = !passwordVisible }) {
            Icon(
                imageVector = if (passwordVisible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                contentDescription = connectionPasswordVisibilityDescription(passwordVisible),
            )
        }
    },
    singleLine = true,
    modifier = Modifier.fillMaxWidth(),
)
```

- [ ] **Step 4: Run the focused tests to verify the implementation passes**

Run: `./gradlew :app:testDebugUnitTest --tests 'com.omnitome.app.ui.connection.ConnectionScreenTest' --console=plain`

Expected: PASS with all three password-field behavior tests green.

- [ ] **Step 5: Inspect the diff for scope and credential safety**

Run: `git diff --check && git diff -- app/src/main/kotlin/com/omnitome/app/ui/connection/ConnectionScreen.kt app/src/test/kotlin/com/omnitome/app/ui/connection/ConnectionScreenTest.kt`

Confirm that the change is limited to password-field presentation/configuration and that no password is written to logs, persistence, navigation arguments, or new state outside the composable.

### Task 3: Verify the app module

**Files:**
- No additional files.

- [ ] **Step 1: Run the complete app JVM unit-test suite**

Run: `./gradlew :app:testDebugUnitTest --console=plain`

Expected: exit code 0 with no failing tests.

- [ ] **Step 2: Compile the debug app**

Run: `./gradlew :app:assembleDebug --console=plain`

Expected: exit code 0 and a generated debug APK.

- [ ] **Step 3: Review repository state and final diff**

Run: `git status --short && git diff --stat HEAD`

Confirm that the implementation, focused test, and approved design/plan documentation are the only task files changed; preserve the pre-existing untracked `.superpowers/brainstorm/` directory.
