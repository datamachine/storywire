# Audiobookshelf password field design

## Goal

Improve the Audiobookshelf connection form so password entry does not invite keyboard autocomplete and users can temporarily inspect what they entered.

## Design

Keep the change local to `ConnectionScreen`. Configure the password `OutlinedTextField` with password keyboard options, including password keyboard type and disabled autocorrect. Keep `PasswordVisualTransformation` as the default presentation.

Add a composable-local Boolean visibility state, initialized to `false`. Use it to switch between masked and plain text. Add a trailing `IconButton` using the existing Material icons dependency; its content description must be `Show password` while masked and `Hide password` while visible. The password value remains controlled by the existing ViewModel and is never persisted or logged.

## Verification

Compile the app and run the relevant app unit-test task. Inspect the final diff to confirm that only the connection form and this focused design documentation changed, apart from workflow-generated files already present in the worktree.
