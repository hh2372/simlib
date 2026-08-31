# SimLib

SimLib 是一个以 **LOD 世界镜像与传感器仿真** 为骨干的 Java 引擎。它维护地形、动态实体和表面信号，在同一套世界快照上提供遮挡传播、红外成像、雷达扫描、跟踪、时序补偿与调试可视化。

项目由三个 Gradle 模块组成：

- `core`：后端中立的 Java 17 引擎，不依赖 Minecraft、Forge、NeoForge 或客户端渲染类。
- `forge-1.20.1`：Minecraft Forge 1.20.1 与 Valkyrien Skies 接入层，使用 Java 17。
- `neoforge-1.21.1`：Minecraft NeoForge 1.21.1 与 Sable 接入层，使用 Java 21。

## 文档入口

- [项目概览](OVERVIEW.md)：架构、能力边界、公共 API 入口、构建验证与已知限制；开始使用前先读此文档。
- [雷达客户端显示契约](docs/radar-client-display-contract.md)：服务端雷达原始输出与客户端 PPI/杂波重建约定。
- `docs/api/`：core API javadoc（`gradlew :core:javadoc` 生成）。

## 快速验证

```powershell
.\gradlew.bat :core:test
.\gradlew.bat :forge-1.20.1:compileJava :neoforge-1.21.1:compileJava
.\gradlew.bat :core:runLodWebPreview 
```

构建与测试需在 Windows 侧执行 `gradlew.bat`（其他 shell 环境经 `cmd.exe` 或 `powershell.exe` 调用，见概览 §14）。

娱乐的小玩意，不保证100%仿真，仅体现个人理解。

## License

GPL-3.0，见 [LICENSE](LICENSE)。
