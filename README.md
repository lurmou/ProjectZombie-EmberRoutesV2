# Ember Routes（余烬商路）

Project Zomboid Build 42 模组，添加真人 NPC、据点仓储和编队随从。开发中，当前版本 0.1.0，仅支持单人。

## 已实现

- 据点划区：左键拖框圈定领地，自动扫描领地内全部楼层（含地下室）的容器并建索引，物品增减实时更新。物资都是游戏内真实物品，不生成、不复制。
- NPC：真实角色，有外观、背包、穿戴和状态，可存档。离屏卸载后返回，角色与物品不变。
- NPC 自主行为：吃饭、睡觉、按分区规则分拣物资；通过据点终端下单后，由 NPC 把物资送到指定位置。
- 编队：用 SquadHUD 和环形菜单指挥随从，四种阵型可切换，随从自动上下车。战斗逻辑在 Java 层（EmberSquadDirector）。

## 开发中 / 规划

- M3：NPC 行为系统（状态树）、智能分拣、据点终端（进行中）
- M5：生产工种——伐木、农耕、烹饪、工坊订单
- M6：多据点易物、真车商队、电台播报

进度和设计见 [docs/MODULE_MAP.md](docs/MODULE_MAP.md) 和 [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)。

## 要求

- Project Zomboid Build 42.21 或更高
- 前置（加载顺序在前）：ZombieBuddy 2.3.4、[EmberUI](https://github.com/lurmou/ProjectZombie-EmberUI)

## 安装

还没有创意工坊版本，手动安装：

1. 下载本仓库。
2. 把 `Contents/mods/EmberRoutes` 复制到 `Zomboid/mods` 目录。
3. 同样装好两个前置模组。
4. 游戏内按 ZombieBuddy → EmberUI → EmberRoutes 的顺序启用。

注意：开发期更新不保证兼容旧存档，升级后建议开新档。

## 构建

根目录运行 `./build.ps1`（双语校验、Java 编译、打包）。Java 源码在 `java-src/`，用 Gradle 构建。

## 仓库结构

```text
Contents/mods/EmberRoutes/42/   模组本体（mod.info、Lua、动画、jar）
java-src/                       Java 源码
docs/                           架构、路线图、V1 复盘
build.ps1                       一键构建
```

## Issue / PR

报 bug 请带上游戏版本、复现步骤和 `console.txt` 里的相关日志。提 PR 前先看 [AGENTS.md](AGENTS.md) 的项目规范。

## License

MIT
