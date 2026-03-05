package InterruptModule

import chisel3._
import chisel3.util._
import org.chipsalliance.cde.config.Parameters
import org.chipsalliance.diplomacy.lazymodule._
import InterruptHandler.TLInterruptHandler
import PCIeAdapter.XDMAInterruptAdapter
import freechips.rocketchip.tilelink.{TLFIFOFixer, TLXbar}
import freechips.rocketchip.amba.axi4._
import freechips.rocketchip.diplomacy.{AddressSet, IdRange}
import freechips.rocketchip.devices.tilelink.{DevNullParams, TLError}

// Top Module for Simple XDMA Test, 包含一个 TLXbar 和一个 TLError 以处理未映射的访问
class XDMAInterruptModule(
    base:          BigInt = 0x0,
    numInterrupts: Int    = 32,
    groupSize:     Int    = 32
  )(
    implicit p:    Parameters)
    extends LazyModule {

    val coreModule = LazyModule(new InterruptModule(base = base, numInterrupts = numInterrupts, groupSize = groupSize))

    val xdmaNode = AXI4MasterNode(
      Seq(
        AXI4MasterPortParameters(
          masters = Seq(
            AXI4MasterParameters(
              name      = "XDMA_Master",
              id        = IdRange(0, 1),
              aligned   = true,
              maxFlight = Some(1)
            )
          )
        )
      )
    )

    val errorOffset  = BigInt(1) << log2Ceil(coreModule.handler.MAX_ADDR)
    val errorAddress = base + errorOffset
    val errorMask    = (BigInt(1) << log2Ceil(errorOffset)) - 1
    val errorDevice  = LazyModule(
      new TLError(
        DevNullParams(
          address     = Seq(AddressSet(errorAddress, errorMask)),
          maxAtomic   = 8,
          maxTransfer = 64
        ),
        beatBytes = 8
      )
    )

    val xbar = TLXbar()

    val axi4ToTL = LazyModule(new AXI4ToTL(false))

    val fifoFixer = TLFIFOFixer(TLFIFOFixer.allFIFO)

    xbar             := fifoFixer := axi4ToTL.node := xdmaNode
    coreModule.node  := xbar
    errorDevice.node := xbar

    class XDMAInterruptModuleImp extends LazyModuleImp(this) {
        val io = IO(coreModule.module.io.cloneType)
        coreModule.module.io <> io

        val axi4_lite = IO(Flipped(xdmaNode.out.head._1.cloneType))
        xdmaNode.out.head._1 <> axi4_lite
    }

    lazy val module = new XDMAInterruptModuleImp
}
