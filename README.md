# PCIe Interrupt Handler

一个用于 PCIe XDMA 的中断处理模块。它提供了一个可以通过 TileLink 访问的中断控制器，以及一个用于连接 XDMA 用户中断端口的适配器。

## 功能简介

本项目包含以下核心组件：

1.  **TLInterruptHandler**:
    *   作为 TileLink 从设备 (Slave) 工作。
    *   管理中断状态 (Status) 和使能 (Enable)。
    *   提供 64 位 Mailbox 寄存器。
这是一个用于 PCIe XDMA 的中断处理模块。它提供了一个可以通过 TileLink 访问的中断控制器，以及一个用于连接 XDMA 用户中断端口的适配器。
## 功能简介

本项目包含以下核心组件：
1.  TLInterruptHandler:
    *   作为 TileLink 从设备 (Slave) 工作。
    *   管理中断状态 (Status) 和使能 (Enable)。
    *   提供 64 位 Mailbox 寄存器。

2.  XDMAInterruptAdapter:
    *   将输入的中断信号聚合，适配 XDMA 的 User Interrupt 接口。
    *   由于 XDMA 支持的用户中断数量有限（通常最多 16 个），适配器会将多个中断源逻辑“或”合并。

3.  InterruptModule:
    *   顶层封装模块，将 `TLInterruptHandler` 和 `XDMAInterruptAdapter` 连接起来。
## 集成方法

在项目中实例化 `InterruptModule`：

```scala
// 实例化模块
// base: 寄存器访问基地址
// numInterrupts: 支持的中断总数
// groupSize: 每个 XDMA 中断线聚合的中断数量
val interruptModule = LazyModule(new InterruptModule(base = 0x1000, numInterrupts = 32, groupSize = 32))

// 连接 TileLink 节点到系统总线
// 注意：请根据实际情况添加 TLFragmenter 等适配器
yourBus.coupleTo("interrupt_handler") { interruptModule.node := _ }

// 在 Module 实现中连接 IO
// 将 usr_irq_req 连接到 XDMA IP 的 user interrupt request 端口
// 将 usr_irq_ack 连接到 XDMA IP 的 user interrupt ack 端口
val io = IO(new Bundle {
  val xdma = new XDMAIOBundle(1) // 根据配置调整宽度
})
io.xdma <> interruptModule.module.io
```

## 寄存器映射

| 偏移     | 名称         | 位宽   | 功能                  |
| ------ | ---------- | ---- | ------------------- |
| `0x00` | `STATUS`   | `32` | 中断状态                |
| `0x04` | `ENABLE`   | `32` | 中断使能，是否响应相关中断源      |
| `0x08` | `SET`      | `32  | 中断置位，拉高对应中断线，写`1`置位 |
| `0x0C` | `CLEAR`    | `32` | 中断清除，清除对应中断线，写`1`清零 |
|        | ...        |      |                     |
|        | `MAILBOX0` | `64` | 中断0的Mailbox         |
|        | `MAILBOX1` | `64` | 中断1的Mailbox         |
|        | `MAILBOX2` | `64` | 中断2的Mailbox         |
|        | `MAILBOX3` | `64` | 中断3的Mailbox         |
|        | ...        |      |                     |

Mailbox寄存器位于所有控制寄存器之后，若中断源为32，则MAILBOX0寄存器的地址为`0x10`.


