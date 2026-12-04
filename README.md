# ADT4IDEA

ABAP Development Tools for IntelliJ IDEA — 把 SAP 官方 `SAPSE.adt-vscode` 的核心能力（ADT REST + ABAP Language Server）带进 IDEA。

> 个人 PoC 项目，与 SAP 无关。官方扩展闭源（SAP Developer License），本项目全部代码独立实现，
> 协议参考开源实现 [abap-adt-api](https://github.com/larshp/abap-adt-api)（Apache-2.0）。

## 架构

```
IDEA 插件
├── REST 客户端 (Kotlin, java.net.http)     ← Phase 1  ✓ 骨架
│   ├── /sap/bc/adt/discovery              能力协商
│   ├── /sap/bc/adt/repository/nodestructure  对象树
│   └── (后续: source/activate/checkruns/transports...)
├── ABAP Repository ToolWindow             ← Phase 1  ✓ 骨架
├── LSP 接入                               ← Phase 2 计划
│   └── 调用官方扩展自带的 adt-lsc（无头 Equinox，标准 lsp4j/stdio，
│       作为外部进程启动，不修改不内嵌其代码）
└── 调试器                                  ← Phase 4 计划
```

## 构建

```bash
./gradlew build          # 需要 JDK 21+
./gradlew runIde         # 打开沙箱 IDEA 试运行
```

## 参考仓库（见上级目录 ADT4IDEA/）

- `adt-vscode-unlocked` — 官方扩展内部结构情报（类名/机制），MIT
- `abap-adt-api` — ADT REST 协议活文档
- `vscode_abap_remote_fs` — 社区产品形态参照
