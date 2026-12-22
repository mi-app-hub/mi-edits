# Models

The photo editor's on-phone models. They don't ship in the app: it downloads them from this repo's **models** release
(a prerelease, so the update check never mistakes it for a version) the first time a tool is used, and checks each
against the SHA-256 in that release's `models.json` (`app/src/main/java/com/jlees/miedits/photo/Models.kt`).

`models.json` lists each model as `id` (`select`, `erase`, and `upscale` for Enhance), `format` (the inputs and outputs the app's code
expects), `file`, `sha256` and `bytes`. The app takes the last entry for its id and format.

## Replacing a model

1. Put the new file here **under a new name** (say `migan_512-2.tflite`). Phones that are partway through downloading
   the old one can still finish.
2. Point its entry in `models.json` at the new file.
3. Run `./publish.sh`. It fills in the hashes and sizes, uploads the files and then the list.
4. Commit `models.json`. The `.tflite` files aren't in git; they live in the release.

Phones read the list at most once a day, when one of the tools is used. The next time the tool is used after that,
they offer the new model ("Update Erase?"). Until someone says yes, the old model keeps working.

## A model that needs different code

When a new model has different inputs or outputs, the app's code has to change too. Bump that model's `format` in
`Models.kt` and **add** a new entry with the new format. Keep the old entry: apps that haven't updated yet still use it.

Update `LICENSES.md` for any new model.
