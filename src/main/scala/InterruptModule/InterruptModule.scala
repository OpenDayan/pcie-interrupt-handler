package InterruptModule

import chisel3._
import chisel3.util._
import org.chipsalliance.cde.config.Parameters
import org.chipsalliance.diplomacy.lazymodule._
import InterruptHandler.TLInterruptHandler
import PCIeAdapter.XDMAInterruptAdapter
import freechips.rocketchip.tilelink.{TLBuffer, TLFIFOFixer, TLXbar}
import freechips.rocketchip.diplomacy.{AddressSet, IdRange}

/** 基础中断模块，使用 TileLink 接口 包含 TLInterruptHandler 和 XDMAInterruptAdapter
  */
class InterruptModule(
    base:          BigInt,
    numInterrupts: Int = 32,
    groupSize:     Int = 32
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
