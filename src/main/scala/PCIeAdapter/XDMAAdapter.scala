package PCIeAdapter

import chisel3._
import chisel3.util._
import org.chipsalliance.cde.config.Parameters
import org.chipsalliance.diplomacy.lazymodule._
import freechips.rocketchip.interrupts.IntSinkNode
import freechips.rocketchip.interrupts.IntSinkPortSimple

class XDMAInterruptAdapter(
    groupSize:  Int = 32
  )(
    implicit p: Parameters)
    extends LazyModule {
    val intNode = IntSinkNode(IntSinkPortSimple())

    class XDMAInterruptAdapterImp extends LazyModuleImp(this) {
        val (inSignals, _) = intNode.in(0)

        val totalInterrupts = inSignals.size
        val totalGroups     = (totalInterrupts + groupSize - 1) / groupSize

        require(totalGroups <= 16, "XDMA supports up to 16 user interrupts")

        case class XDMAIOBundle(numInterrupts: Int) extends Bundle {
            val usr_irq_req = Input(UInt(numInterrupts.W))
            val usr_irq_ack = Output(UInt(numInterrupts.W))
        }

        val io = IO(Flipped(XDMAIOBundle(totalGroups)))

        io.usr_irq_ack := DontCare

        val aggregatedSignals = inSignals
            .grouped(groupSize)
            .map { group =>
                group.reduce(_ || _)
            }
            .toSeq

        io.usr_irq_req := VecInit(aggregatedSignals).asUInt
    }

    lazy val module = new XDMAInterruptAdapterImp
}
