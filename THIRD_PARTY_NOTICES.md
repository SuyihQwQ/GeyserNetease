# 第三方组件与许可声明

本仓库自身以 **MIT License** 发布，完整文本见 [LICENSE](LICENSE)（与上游 GeyserNetease 相同）。

本扩展在运行和构建时使用以下第三方组件。各组件版权归其原作者所有，本仓库仅按其许可证使用。

## 1. 随扩展 JAR 分发（shadowJar 内置）

| 组件 | 版本 | 许可证 | 项目地址 |
|---|---|---|---|
| SnakeYAML | 2.2 | Apache License 2.0 | https://bitbucket.org/snakeyaml/snakeyaml |
| Jackson Annotations | 2.17.0 | Apache License 2.0 | https://github.com/FasterXML/jackson-annotations |
| Jackson Core | 2.17.0 | Apache License 2.0 | https://github.com/FasterXML/jackson-core |
| Jackson Databind | 2.17.0 | Apache License 2.0 | https://github.com/FasterXML/jackson-databind |
| Jackson Dataformat YAML | 2.17.0 | Apache License 2.0 | https://github.com/FasterXML/jackson-dataformats-text |
| jose4j | 0.9.4 | Apache License 2.0 | https://bitbucket.org/b_c/jose4j |

上述组件在构建时会被重定位（relocate）到 `nc.geyserext.shaded.*` 包下，许可证仍归原作者所有。
Apache License 2.0 全文：https://www.apache.org/licenses/LICENSE-2.0

## 2. 由 Geyser 运行时提供（不随本扩展 JAR 分发）

以下组件来自 Geyser 2.12.2 及其运行时依赖，本扩展只在编译期引用、运行时由 Geyser 提供：

| 组件 | 版本 | 许可证 | 项目地址 |
|---|---|---|---|
| Geyser (GeyserMC) | 2.12.2 | MIT | https://github.com/GeyserMC/Geyser |
| Cloudburst Protocol (`common`, `bedrock-codec`, `bedrock-connection`) | 3.0.0.Beta15 | Apache License 2.0 | https://github.com/CloudburstMC/Protocol |
| Cloudburst NBT | 3.1.0.Final | Apache License 2.0 | https://github.com/CloudburstMC/NBT |
| Cloudburst Network (`netty-transport-raknet`, `netty-transport-nethernet`) | 2.0.0.CR6 | Apache License 2.0 | https://github.com/CloudburstMC/Network |
| Netty | 4.2.20.Final | Apache License 2.0 | https://github.com/netty/netty |
| Gson | 2.10.1 | Apache License 2.0 | https://github.com/google/gson |
| fastutil | 8.5.15 | Apache License 2.0 | https://github.com/vigna/fastutil |
| Cloudburst Math | 2.0 | MIT | https://github.com/CloudburstMC/Math |
| libdatachannel-java | 0.24.6.0 | MIT | https://github.com/Opencollab/libdatachannel-java |
| libdatachannel / libjuice（NetherNet 原生库） | 随 Geyser | MPL-2.0 | https://github.com/paullouisageneau/libdatachannel |

## 3. 协议数据与参考实现

- `src/main/java/org/cloudburstmc/protocol/bedrock/codec/` 下的编解码器与序列化器是在 **Cloudburst Protocol**（Apache License 2.0）和 **Geyser**（MIT）的类之上修改的网易适配代码，按原许可证保留；其中 `netease/serializer/` 同时包含本扩展新增的网易私有包实现。
- `src/main/resources/netease/` 下的 1.21.130 方块、物品、标签等协议数据文件，来自 Geyser 项目（MIT）及相关公开协议资料，仅用于网易客户端兼容。
- 协议实现参考了以下公开资料（仅作协议研究参考，不包含其代码）：
  - [mc-dreamland/Geyser](https://github.com/mc-dreamland/Geyser)
  - [NEMCBridge 网易 3.10 协议文档](https://github.com/UCKETX/NEMCBridge/blob/main/docs/netease-3.10.md)
  - [MapleFeath-LC/GeyserNetease-Fixed](https://github.com/MapleFeath-LC/GeyserNetease-Fixed)
  - [Happy2018new/nemc-tan-lobby-solver](https://github.com/Happy2018new/nemc-tan-lobby-solver)

## 4. 可选集成（不随本扩展分发）

- Floodgate 2.2.x（MIT，https://github.com/GeyserMC/Floodgate）：Geyser 侧的认证插件，本扩展只做兼容适配，不打包其代码。
- Velocity / Spigot / Paper 等 Geyser 平台：由用户自行安装。

## 5. 说明

- 本文件仅用于说明依赖来源与许可，不构成法律意见。
- 若需再分发本扩展 JAR，请保留本文件与 [LICENSE](LICENSE)，并遵守上述各组件的许可证要求（尤其是 Apache License 2.0 与 MPL-2.0）。
- 历史 Go 参考实现 NeteaseBedrockGateway 位于独立仓库 <https://github.com/DHY0627/NeteaseBedrockGateway>，不随本仓库分发；其第三方组件与许可见该仓库的 README / LICENSE 及源码头部声明。
