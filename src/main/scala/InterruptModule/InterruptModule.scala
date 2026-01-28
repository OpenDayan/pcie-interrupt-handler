package InterruptModule

import chisel3._
import chisel3.util._
import org.chipsalliance.cde.config.Parameters
import org.chipsalliance.diplomacy.lazymodule._
import InterruptHandler.TLInterruptHandler
import PCIeAdapter.XDMAInterruptAdapter
import freechips.rocketchip.tilelink.TLBuffer

class InterruptModule(
    implicit p: Parameters)
    extends LazyModule {
    val handler = LazyModule(new TLInterruptHandler(base = 0x1000, numInterrupts = 65))

    val adapter = LazyModule(new XDMAInterruptAdapter(groupSize = 32))

    adapter.intNode := handler.intNode

    val node = TLBuffer()

    node := handler.node

    lazy val module = new LazyModuleImp(this) {
        val io = IO(new Bundle {
            val to_xdma_usr_irq = Output(UInt(3.W))
        })

        io.to_xdma_usr_irq := adapter.module.io.usr_irq_req
    }
}
