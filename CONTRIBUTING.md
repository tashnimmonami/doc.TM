# Contributing

Read the [product specification](docs/PRODUCT_SPEC.md), [roadmap](docs/ROADMAP.md) and [design system](docs/DESIGN_SYSTEM.md). For a general bug or proposal, open a GitHub issue with the affected app version, Android version, expected behavior and a synthetic example. Use the [private reporting process](SECURITY.md) for security and privacy problems.

1. Set up the SDK using the [build guide](docs/BUILD.md), then make a focused change on a branch.
2. Keep features offline and native to Kotlin and Compose. Use Android’s system picker for imports and user-initiated saves. Keep working files in private cache and document data, paths and passwords out of logs.
3. Use Android string resources for UI text. Check 48 dp touch targets, system insets and enlarged fonts when editing screens.
4. Use synthetic test inputs. Keep personal documents, device captures, signing material and local build settings outside Git.
5. Run the [applicable checks](docs/TESTING.md) and record the outcomes in [Progress](docs/PROGRESS.md). In the pull request, include device, API and ABI details, and note any unverified behavior.

The project license is pending owner approval. Review the repository license before submitting changes for public redistribution. Include upstream license and notice files when proposing a new redistributed dependency.
