# CI

`test-workflow.yml` is the workflow that runs `./gradlew test` and `./gradlew assembleDebug` on every
push to main and to `feat/**`.

It is not in `.github/workflows/` because the GitHub token this machine uses has no `workflow` scope,
so GitHub refuses any push that creates a workflow file:

    refusing to allow an OAuth App to create or update workflow `.github/workflows/test.yml`
    without `workflow` scope

To switch it on, move the file to `.github/workflows/test.yml` with a token that has the `workflow`
scope, or paste its contents into the GitHub web editor once.

Until then the same commands are run by hand and their output recorded in the commit message and in
`docs/RECOGNITION-AUDIT.md`.
