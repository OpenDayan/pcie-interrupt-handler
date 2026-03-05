package InterruptModule

import chisel3._
import chisel3.util._
import org.chipsalliance.cde.config.Parameters
import org.chipsalliance.diplomacy.lazymodule._
import InterruptHandler.TLInterruptHandler
import PCIeAdapter.XDMAInterruptAdapter
import freechips.rocketchip.tilelink.{TLBuffer, TLXbar, TLFIFOFixer}
import freechips.rocketchip.amba.axi4._
import freechips.rocketchip.diplomacy.{AddressSet, IdRange}
import freechips.rocketchip.devices.tilelink.{TLError, DevNullParams}

/**
  * 基础中断模块，使用 TileLink 接口
  * 包含 TLInterruptHandler 和 XDMAInterruptAdapter
  */
class InterruptModule(
    base:          BigInt = 0x1000,
    numInterrupts: Int    = 32,
    groupSize:     Int    = 32
  )(
    implicit p:    Parameters)
    extends LazyModule {
    val handler = LazyModule(new TLInterruptHandler(base = base, numInterrupts = numInterrupts))

    val adapter = LazyModule(new XDMAInterruptAdapter(groupSize = groupSize))

    adapter.intNode := handler.intNode

    // TileLink 输入节点，供外部 TileLink Master 连接
    val node = TLBuffer()

    handler.node := node

    class InterruptModuleImp extends LazyModuleImp(this) {
        val io = IO(adapter.module.io.cloneType)
        adapter.module.io <> io
    }

    lazy val module = new InterruptModuleImp
}

/**
  * XDMA 中断模块，将 XDMA 的 AXI-Lite Master 接入到 TileLink 总线
  * 
  * 功能：
  * 1. 接收 XDMA 提供的 AXI-Lite Master 接口
  * 2. 将 AXI-Lite 转换为 TileLink，用于访问 InterruptHandler 中的寄存器
  * 3. 将中断信号通过 XDMAInterruptAdapter 聚合后输出给 XDMA
  *
  * @param base          InterruptHandler 寄存器基地址
  * @param numInterrupts 中断数量
  * @param groupSize     每组中断的数量（用于聚合）
  * @param errorAddress  TLError 设备地址（用于处理非法地址访问）
  */
class XDMAInterruptModule(
    base:          BigInt = 0x1000,
    numInterrupts: Int    = 32,
    groupSize:     Int    = 32,
    errorAddress:  BigInt = 0x0
  )(
    implicit p:    Parameters)
    extends LazyModule {

    // TileLink 中断处理器
    val handler = LazyModule(new TLInterruptHandler(base = base, numInterrupts = numInterrupts))

    // XDMA 中断适配器
    val adapter = LazyModule(new XDMAInterruptAdapter(groupSize = groupSize))

    // 连接中断信号：handler 的中断输出 -> adapter 的中断输入
    adapter.intNode := handler.intNode

    // 创建 AXI4 Master 节点（XDMA 提供的 AXI-Lite Master）
    val xdmaNode = AXI4MasterNode(
      Seq(
        AXI4MasterPortParameters(
          masters = Seq(
            AXI4MasterParameters(
              name      = "XDMA_Master",
              id        = IdRange(0, 1), // AXI-Lite 通常只用一个 ID
              aligned   = true,          // XDMA 访问通常是地址对齐的
              maxFlight = Some(1)        // 限制最大在途交易数为 1
            )
          )
        )
      )
    )

    // TLError 设备 - AXI4ToTL 需要这个设备来处理非法地址访问
    val errorDevice = LazyModule(new TLError(
      DevNullParams(
        address     = Seq(AddressSet(errorAddress, 0xfff)),
        maxAtomic   = 8,
        maxTransfer = 64
      ),
      beatBytes = 8
    ))

    // 创建 TileLink Xbar 来连接多个 slave
    val xbar = TLXbar()

    // AXI4 到 TileLink 转换器
    val axi4ToTL = LazyModule(new AXI4ToTL(false))

    // TLFIFOFixer 用于解决 FIFO ID 不一致问题
    // AXI4ToTL 要求所有下游设备有相同的 fifoId
    val fifoFixer = TLFIFOFixer(TLFIFOFixer.allFIFO)

    // 连接拓扑：
    // xdmaNode (AXI4 Master) -> axi4ToTL -> fifoFixer -> xbar -> handler.node (寄存器)
    //                                                        -> errorDevice.node (错误处理)
    xbar := fifoFixer := axi4ToTL.node := xdmaNode
    handler.node := xbar
    errorDevice.node := xbar

    class XDMAInterruptModuleImp extends LazyModuleImp(this) {
        // 暴露 XDMA 中断接口
        val io = IO(adapter.module.io.cloneType)
        adapter.module.io <> io

        // 暴露 AXI4-Lite 接口给外部 XDMA
        // 使用 Flipped 因为 xdmaNode.out 是从模块内部视角看的输出（驱动 slave）
        // 但我们需要从外部接收 XDMA 的信号，所以需要翻转
        val axi4_lite = IO(Flipped(xdmaNode.out.head._1.cloneType))
        xdmaNode.out.head._1 <> axi4_lite
    }

    lazy val module = new XDMAInterruptModuleImp
}
