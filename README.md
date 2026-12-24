# FlyFish

A UCI chess engine in Rust, ported from [cesp99/fly-chess](https://github.com/cesp99/fly-chess) (MIT, Carlo Esposito).

## Supported targets

| OS | Architectures |
|---|---|
| Linux | x86_64, i686, aarch64, armv7, riscv64 |
| Windows | x86_64, aarch64 |
| macOS | x86_64, aarch64 |
| Android | aarch64, armv7 |

## Build

    cargo build --release --locked

GitHub Actions builds every target. Push a `v*` tag to publish a release.

## Model

Release binaries contain the weights. Nothing else to download.

To embed them in your own build, put `brain.json` and `brain.flyb.gz` from
[Hugging Face](https://huggingface.co/cesp99/fly-chess/tree/main/web) into `model/`, then run:

    cargo build --release --locked --features embed

A `model` folder next to the binary, or a folder given as the first argument, overrides the built-in weights.

## Usage

Add the binary as a UCI engine in your chess GUI.

## Android

1. Install `flyfish-arm64-v8a.apk` (or `armeabi-v7a` for 32-bit phones) from Releases.
2. Open DroidFish, then Manage Chess Engines, and select FlyFish.

The APK uses the Open Exchange engine interface.

### Signing

To let updates install over each other, create one key and add two repository secrets:

    keytool -genkeypair -keystore flyfish.jks -alias flyfish -keyalg RSA -keysize 2048 -validity 10000
    base64 -w0 flyfish.jks

`KEYSTORE_BASE64` is the output of the second command. `KEYSTORE_PASSWORD` is the password you chose.

## Test

    git clone https://github.com/cesp99/fly-chess ../fly-chess
    cargo build --release
    node parity.mjs ../fly-chess

The test uses synthetic random weights and compares against the JavaScript engine.

## Options

| Name | Default | Meaning |
|---|---|---|
| Threads | up to 4 | Threads used by the network |
| Guard | 4 | Depth of the classical alpha-beta check on top of the network, 0 to 6 |
| Ponder | false | Think on the opponent's time |

Set `Guard` to 0 to play with the fly network and tree search only.

## References

- Engine and weights: [cesp99/fly-chess](https://github.com/cesp99/fly-chess)
- Protocol: [UCI specification](https://gist.github.com/DOBRO/2592c6dad754ba67e6dcaec8c90165bf)

## License

- Code: MIT.
- FlyWire data: CC BY-NC 4.0 (non-commercial).
