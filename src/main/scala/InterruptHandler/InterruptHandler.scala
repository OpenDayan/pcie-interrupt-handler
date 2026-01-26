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

object InterruptHandler {
    def getRegisterWidth(num_interrupts: Int): Int = (num_interrupts + 31) / 32 * 32
    def getStatusAddr(num_interrupts:    Int): Int = 0
    def getEnableAddr(num_interrupts:    Int): Int = getRegisterWidth(num_interrupts) / 8
    def getSetAddr(num_interrupts:       Int): Int = getRegisterWidth(num_interrupts) / 4
    def getClearAddr(num_interrupts:     Int): Int = getRegisterWidth(num_interrupts) * 3 / 8
}

class InterruptHandler(num_interrupts: Int = 32) extends Module {
    val registerWidth = InterruptHandler.getRegisterWidth(num_interrupts)
    val bufferWidth   = 64
    val maxAddress    = (registerWidth / 8) * 4 + (num_interrupts * (bufferWidth / 8))
    val addressWidth  = log2Ceil(maxAddress)

    val io = IO(new Bundle {
        val regbus       = new GenericRegBus(addrWidth = addressWidth, dataWidth = registerWidth)
        val intr_signals = Output(UInt(registerWidth.W))
    })

    val status = RegInit(0.U(registerWidth.W))
    val enable = RegInit(0.U(registerWidth.W))

    val status_address = InterruptHandler.getStatusAddr(num_interrupts).U(addressWidth.W)
    val enable_address = InterruptHandler.getEnableAddr(num_interrupts).U(addressWidth.W)
    val set_address    = InterruptHandler.getSetAddr(num_interrupts).U(addressWidth.W)
    val clear_address  = InterruptHandler.getClearAddr(num_interrupts).U(addressWidth.W)

    io.regbus.rdata := 0.U

    when(io.regbus.wen) {
        switch(io.regbus.addr) {
            is(enable_address) {
                enable := io.regbus.wdata
            }
            is(set_address) {
                status := status | io.regbus.wdata
            }
            is(clear_address) {
                status := status & (~io.regbus.wdata)
            }
        }
    }.elsewhen(io.regbus.ren) {
        switch(io.regbus.addr) {
            is(status_address) {
                io.regbus.rdata := status
            }
            is(enable_address) {
                io.regbus.rdata := enable
            }
        }
    }

    io.intr_signals := status & enable
}
