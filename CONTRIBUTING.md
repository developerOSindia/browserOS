# Contributing to browserOS

1. Fork the repository and create a branch.
2. Keep pure-Java modules (`Policy`, `Hls`, `privacy/*`, `agent/*`) free of Android imports.
3. Never commit API keys, signing keys, APKs, AABs, or model weights.
4. Run `sh test.sh` and `gradle --no-daemon assembleFossDebug assembleStandardDebug`.
5. Update `IMPLEMENTATION_STATUS.md` accurately for any changed feature.
