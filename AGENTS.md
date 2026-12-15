# Working on docᵀᴹ

- Keep the product a native Kotlin and Compose Android app. Follow the written product spec and the references listed under `docs/design/references/`.
- Preserve the app’s offline boundary. Keep internet permission out of every installed variant. Use synthetic test documents.
- Use the Android Storage Access Framework for imports and user-initiated saves. Keep staged data and generated intermediate files inside private cache. Avoid document contents, file paths and passwords in logs.
- Add user-facing strings to Android resources. Maintain 48 dp touch targets, system insets and layouts for enlarged fonts.
- Run applicable tests and update `docs/PROGRESS.md` with executed checks and their results.
- Keep signing material and private files outside the repository. Ask the owner before choosing a project license or publishing a build. Push only with explicit authorization.
