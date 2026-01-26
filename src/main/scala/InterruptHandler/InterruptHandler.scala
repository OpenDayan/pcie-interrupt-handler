package InterruptHandler

import chisel3._
import chisel3.util._
import GenericRegBus.GenericRegBus

class InterruptHandler(num_interrupts: Int = 32, busAddrWidth: Int = 32) extends Module {
    val ctrlBytes    = 4 // 32-bit register
    val mailboxBytes = 8 // 64-bit register
    val numWords     = (num_interrupts + 31) / 32
    val regSize      = numWords * ctrlBytes
    val mailboxSize  = num_interrupts * mailboxBytes

    val blockOffsets = Seq.tabulate(5)(i => i * regSize)
    val STATUS_BASE  = blockOffsets(0)
    val ENABLE_BASE  = blockOffsets(1)
    val SET_BASE     = blockOffsets(2)
    val CLEAR_BASE   = blockOffsets(3)
    val MAILBOX_BASE = blockOffsets(4)
    require((MAILBOX_BASE & 7) == 0, "MAILBOX_BASE must be aligned to 8 bytes")
    val MAX_ADDR     = blockOffsets(4) + mailboxSize

    require(
      busAddrWidth >= log2Ceil(MAX_ADDR),
      s"Error: busAddrWidth ($busAddrWidth) is too small! Needs at least ${log2Ceil(MAX_ADDR)} bits to cover range 0x0 to 0x${MAX_ADDR.toHexString}."
    )

    val io = IO(new Bundle {
        val reg_bus      = new GenericRegBus(addrWidth = busAddrWidth, dataWidth = 64)
        val intr_signals = Output(UInt(num_interrupts.W))
    })

    val status = RegInit(VecInit(Seq.fill(numWords)(0.U(32.W))))
    val enable = RegInit(VecInit(Seq.fill(numWords)(0.U(32.W))))

    val mailbox = Reg(Vec(num_interrupts, UInt(64.W)))

    io.intr_signals := status.asUInt & enable.asUInt

    def decodeAndIndex(base: Int, size: Int, wordBytes: Int, numElems: Int): (Bool, UInt) = {
        val start = base.U
        val end   = (base + size).U
        val hit   = io.reg_bus.addr >= start && io.reg_bus.addr < end

        val currentIdxWidth = log2Ceil(numElems)

        val index = ((io.reg_bus.addr - start) >> log2Ceil(wordBytes))(currentIdxWidth - 1, 0)

        (hit, index)
    }

    def decodeCtrl(base: Int): (Bool, UInt) = {
        decodeAndIndex(base, regSize, ctrlBytes, numWords)
    }

    def decodeMailbox(base: Int): (Bool, UInt) = {
        decodeAndIndex(base, mailboxSize, mailboxBytes, num_interrupts)
    }

    io.reg_bus.rdata := 0.U

    val (isStatus, idxStatus)   = decodeCtrl(STATUS_BASE)
    val (isEnable, idxEnable)   = decodeCtrl(ENABLE_BASE)
    val (isSet, idxSet)         = decodeCtrl(SET_BASE)
    val (isClear, idxClear)     = decodeCtrl(CLEAR_BASE)
    val (isMailbox, idxMailbox) = decodeMailbox(MAILBOX_BASE)

    val wdata32 = io.reg_bus.wdata(31, 0)

    when(io.reg_bus.wen) {
        when(isEnable) {
            enable(idxEnable) := wdata32
        }.elsewhen(isSet) {
            status(idxSet) := status(idxSet) | wdata32
        }.elsewhen(isClear) {
            status(idxClear) := status(idxClear) & ~wdata32
        }.elsewhen(isMailbox) {
            mailbox(idxMailbox) := io.reg_bus.wdata
        }
    }
    when(io.reg_bus.ren) {
        when(isStatus) {
            io.reg_bus.rdata := status(idxStatus).pad(64)
        }.elsewhen(isEnable) {
            io.reg_bus.rdata := enable(idxEnable).pad(64)
        }.elsewhen(isMailbox) {
            io.reg_bus.rdata := mailbox(idxMailbox)
        }
    }
}
