# SIM 保号

[![README 访问次数](https://hits.sh/github.com/Lessar762/sim-keepalive.svg?style=flat-square&label=README%20%E8%AE%BF%E9%97%AE&color=007ec6)](https://hits.sh/github.com/Lessar762/sim-keepalive/)
[![发布下载次数](https://img.shields.io/github/downloads/Lessar762/sim-keepalive/total?style=flat-square&label=%E5%8F%91%E5%B8%83%E4%B8%8B%E8%BD%BD&color=2ea44f)](https://github.com/Lessar762/sim-keepalive/releases)
[![GitHub Star 数](https://img.shields.io/github/stars/Lessar762/sim-keepalive?style=flat-square&label=Stars&color=f59e0b)](https://github.com/Lessar762/sim-keepalive/stargazers)

[English](README.md) · [下载 APK](https://github.com/Lessar762/sim-keepalive/releases/latest)

通过指定的 SIM 发出一次小流量请求，适用于将付费数据计入保号活动的预付费号码。

## 用法

1. 启动 Shizuku，打开 App，点 **连接 Shizuku** 并授权。
2. 选保号卡和测试地址，点 **开始保号**。域名解析失败时可换 IP 模式。每次只发一个请求。
3. 到运营商账单查看是否扣费。Lebara 用户可在 MyLebara 查询。App 显示 HTTPS 请求结果，是否计入保号由运营商确认。
4. 需要切卡时点 **切换数据卡**。本地 VPN 由 **开启流量拦截** / **关闭流量拦截** 独立控制。请求结束后，当前数据卡和拦截状态会保留。

## 验证环境

早期版本在 **Google Pixel 10 Pro XL、Android 16、Shizuku** 环境下实测过双卡切换。**v0.11** 已在 Windows 上完成构建和 APK 签名验证。最新版完整流程和 Lebara 实际保号扣费仍待真机确认。

其他手机、Android 版本、Shizuku 配置及运营商尚未验证，使用风险自行承担。漫游可能产生费用，系统服务也可能使用流量。

## 构建

在 Windows 上使用 PowerShell 7.4+ 和 JDK 21，运行 `./build.ps1`。脚本可下载所需的 Android SDK 组件，并生成本地签名的 `output/SIM-Keepalive.apk`。详情见 [Shizuku API 许可证](licenses/Shizuku-API.txt)。
