package InterruptModule

import chisel3._
import chisel3.util._
import org.chipsalliance.cde.config.Parameters
import org.chipsalliance.diplomacy.lazymodule._
import InterruptHandler.TLInterruptHandler
import PCIeAdapter.XDMAInterruptAdapter
import freechips.rocketchip.tilelink.TLBuffer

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
