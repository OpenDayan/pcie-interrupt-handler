package InterruptHandler

import chisel3._
import chisel3.util._

class GenericRegBus(addrWidth: Int, dataWidth: Int) extends Bundle {
    val addr  = Input(UInt(addrWidth.W))
    val wdata = Input(UInt(dataWidth.W))
    val wen   = Input(Bool()) // 写使能：高电平表示写，低电平表示读
    val ren   = Input(Bool()) // 读使能
    val rdata = Output(UInt(dataWidth.W))
}

class InterruptHandler(num_interrupts: Int = 32) extends Module {
    val numWords  = (num_interrupts + 31) / 32
    val wordBytes = 4
    val regSize   = numWords * wordBytes

    // Address offsets
    val STATUS_BASE = 0
    val ENABLE_BASE = STATUS_BASE + regSize
    val SET_BASE    = ENABLE_BASE + regSize
    val CLEAR_BASE  = SET_BASE + regSize
    val MAX_ADDR    = CLEAR_BASE + regSize

    val addressWidth = log2Ceil(MAX_ADDR)

    val io = IO(new Bundle {
        val reg_bus      = new GenericRegBus(addrWidth = addressWidth, dataWidth = 64)
        val intr_signals = Output(UInt(num_interrupts.W))
    })

    val status = RegInit(VecInit(Seq.fill(numWords)(0.U(32.W))))
    val enable = RegInit(VecInit(Seq.fill(numWords)(0.U(32.W))))

    io.intr_signals := status.asUInt & enable.asUInt

    when(io.reg_bus.wen) {
        for (i <- 0 until numWords) {
            when(io.reg_bus.addr === (STATUS_BASE + i * wordBytes).U) {
                status(i) := io.reg_bus.wdata(31, 0)
            }
            when(io.reg_bus.addr === (ENABLE_BASE + i * wordBytes).U) {
                enable(i) := io.reg_bus.wdata(31, 0)
            }
            when(io.reg_bus.addr === (SET_BASE + i * wordBytes).U) {
                status(i) := status(i) | io.reg_bus.wdata(31, 0)
            }
            when(io.reg_bus.addr === (CLEAR_BASE + i * wordBytes).U) {
                status(i) := status(i) & ~io.reg_bus.wdata(31, 0)
            }
        }
    }.elsewhen(io.reg_bus.ren) {
        for (i <- 0 until numWords) {
            when(io.reg_bus.addr === (STATUS_BASE + i * wordBytes).U) {
                io.reg_bus.rdata := status(i).pad(64)
            }
            when(io.reg_bus.addr === (ENABLE_BASE + i * wordBytes).U) {
                io.reg_bus.rdata := enable(i).pad(64)
            }
        }
    }
    io.reg_bus.rdata := 0.U
}
