# SIM Keepalive

[![README views](https://hits.sh/github.com/Lessar762/sim-keepalive.svg?style=flat-square&label=README%20views&color=007ec6)](https://hits.sh/github.com/Lessar762/sim-keepalive/)
[![Release downloads](https://img.shields.io/github/downloads/Lessar762/sim-keepalive/total?style=flat-square&label=Release%20downloads&color=2ea44f)](https://github.com/Lessar762/sim-keepalive/releases)
[![GitHub stars](https://img.shields.io/github/stars/Lessar762/sim-keepalive?style=flat-square&label=Stars&color=f59e0b)](https://github.com/Lessar762/sim-keepalive/stargazers)

[简体中文](README.zh-CN.md) · [Download the APK](https://github.com/Lessar762/sim-keepalive/releases/latest)

An Android utility that makes a small mobile-data request on a selected SIM. It is intended for prepaid plans that count billable data toward keeping a number active.

## Usage

1. Start Shizuku, open the app, and tap **连接 Shizuku** to grant access.
2. Select the SIM and a test endpoint, then tap **开始保号**. If domain resolution fails, try either IP mode. Each run sends one request.
3. Check the carrier's usage or balance history to confirm a charge. For Lebara, use MyLebara. The app reports the HTTPS result, while the carrier determines whether the activity qualifies.
4. Tap **切换数据卡** when you want to switch between the two enabled SIMs. **开启流量拦截** / **关闭流量拦截** controls the local VPN separately. The app leaves both settings as they are when a request ends.

## Tested environment

Earlier builds were tried on a **Google Pixel 10 Pro XL running Android 16 with Shizuku**. Switching between SIMs was observed on that device. **v0.11** was built and its APK signature verified on Windows. The complete v0.11 flow and a qualifying Lebara charge still need device-side confirmation.

Other phones, Android versions, Shizuku setups, and carriers are unverified. Use them at your own risk. Roaming may incur charges, including traffic from system services.

## Build

On Windows with PowerShell 7.4+ and JDK 21, run `./build.ps1`. The script can download the Android SDK components it needs and writes a locally signed APK to `output/SIM-Keepalive.apk`. See the [Shizuku API license](licenses/Shizuku-API.txt).
