package InterruptHandler

import chisel3._
import chisel3.util._

class GenericRegBus(addrWidth: Int, dataWidth: Int) extends Bundle {
    val addr  = Input(UInt(addrWidth.W))
    val wdata = Input(UInt(dataWidth.W))
    val wen   = Input(Bool())
    val ren   = Input(Bool())
    val rdata = Output(UInt(dataWidth.W))
}
