package InterruptModule

import chisel3._
import chisel3.util._
import org.chipsalliance.cde.config.Parameters
import org.chipsalliance.diplomacy.lazymodule._
import InterruptHandler.TLInterruptHandler
import PCIeAdapter.XDMAInterruptAdapter
import freechips.rocketchip.tilelink.TLBuffer
import freechips.rocketchip.amba.axi4._
import freechips.rocketchip.diplomacy.IdRange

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

    val node = TLBuffer()

    handler.node := node

    class InterruptModuleImp extends LazyModuleImp(this) {
        val io = IO(adapter.module.io.cloneType)
        adapter.module.io <> io
    }

    lazy val module = new InterruptModuleImp
}

class XDMAInterruptModule(
    base:          BigInt = 0x1000,
    numInterrupts: Int    = 32,
    groupSize:     Int    = 32
  )(
    implicit p:    Parameters)
    extends InterruptModule(base = base, numInterrupts = numInterrupts, groupSize = groupSize) {
    val xdmaNode = AXI4MasterNode(
      Seq(
        AXI4MasterPortParameters(
          masters = Seq(
            AXI4MasterParameters(
              name      = "XDMA_Master", // 给它起个名字
              id        = IdRange(0, 1), // AXI-Lite 通常只用一个 ID
              aligned   = true,          // 建议加上：XDMA 访问通常是地址对齐的
              maxFlight = Some(1)        // <--- 【关键修复】限制最大在途交易数为 1
            )
          )
        )
      )
    )
    val axi4ToTL = LazyModule(new AXI4ToTL(false))
    node := axi4ToTL.node := xdmaNode

    class XDMAInterruptModuleImp extends InterruptModuleImp {
        val axi4_lite = IO(Flipped(xdmaNode.out.head._1.cloneType))
        xdmaNode.in.head._1 <> axi4_lite
    }
    override lazy val module = new XDMAInterruptModuleImp
}
