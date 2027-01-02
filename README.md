# FlyFish

A chess engine and Android app driven by the fruit fly connectome. The Rust engine started as a port of
[cesp99/fly-chess](https://github.com/cesp99/fly-chess) (MIT, Carlo Esposito).

## Android

Install `flyfish-arm64-v8a.apk` (or `armeabi-v7a` for 32-bit phones) from Releases.
Open FlyFish to play against the fly. DroidFish also lists it under Manage Chess Engines.

The app has play, watch, undo, move review, board marks, a brain view you can swipe to rotate, and an NNUE switch.
Training and missions stay in FlyLab on Windows.

## Signing

Releases need the secrets `KEYSTORE_BASE64` and `KEYSTORE_PASSWORD`. Keep the same key so updates install over each other.

## Desktop

Download the binary for your system and add it as a UCI engine. Weights are built in.

## Options

`Threads`, `Guard` (0 to 6, tactical check), `NNUE`, `Ponder`, `EvalFile`.

## Using your own brain

Create a release tagged `model` and attach `final.zip` containing `best4/brain.json`, `best4/brain.flyb`
and `nnue.bin`. `model.sh` repacks them with `pack.py` into the compact format the engine embeds. Without the release the build uses the original cesp99 weights.

## Releases

Every push to `main` publishes a new minor version and refreshes `latest`.

## License

Code: MIT, copyright (c) 2027 ibralyam. Based on cesp99/fly-chess (MIT, Carlo Esposito). FlyWire data and weights: CC BY-NC 4.0, non-commercial.

Piece images: cburnett (Colin M.L. Burnett) and merida (Armando Hernandez Marroquin), GPLv2+,
from [lichess-org/lila](https://github.com/lichess-org/lila/tree/master/public/piece). Source SVG files are there.
