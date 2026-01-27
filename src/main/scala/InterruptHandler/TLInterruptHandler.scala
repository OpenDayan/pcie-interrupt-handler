package InterruptHandler

import chisel3._
import chisel3.util._
import org.chipsalliance.cde.config.Parameters
import org.chipsalliance.diplomacy.lazymodule._
import freechips.rocketchip.resources.SimpleDevice
import freechips.rocketchip.diplomacy.AddressSet
import freechips.rocketchip.regmapper._
import freechips.rocketchip.tilelink.TLRegisterNode

class TLInterruptHandler(
    base:          BigInt,
    numInterrupts: Int = 32
  )(
    implicit p:    Parameters)
    extends LazyModule {

    val ctrlRegisterBytes    = 4 // 32-bit register
    val mailboxRegisterBytes = 8 // 64-bit register
    val numRegisters         = (numInterrupts + 31) / 32
    val ctrlBlockSize        = 4 * ctrlRegisterBytes * numRegisters
    val mailboxBlockSize     = numInterrupts * mailboxRegisterBytes

    val MAILBOX_BASE = ctrlBlockSize
    require((MAILBOX_BASE & 7) == 0, "MAILBOX_BASE must be aligned to 8 bytes")

    val MAX_ADDR = MAILBOX_BASE + mailboxBlockSize
    val mask     = (BigInt(1) << log2Ceil(MAX_ADDR)) - 1

    val device = new SimpleDevice("interrupt-handler", Seq("r-project,interrupt-handler0"))
    val node   =
        TLRegisterNode(address = Seq(AddressSet(base, mask)), device = device, beatBytes = 8, concurrency = 1)

    class InterruptHandlerImp extends LazyModuleImp(this) {
        val status = RegInit(VecInit(Seq.fill(numRegisters)(0.U(32.W))))
        val enable = RegInit(VecInit(Seq.fill(numRegisters)(0.U(32.W))))

        val mailbox = Reg(Vec(numInterrupts, UInt(64.W)))

        val ctrlMapping    = (0 until numRegisters).flatMap { i =>
            val baseOffset = i * 16 // 0x00, 0x10, 0x20...
            val regStatus  = status(i)
            val regEnable  = enable(i)
            Seq(
              // Status: 只读
              (baseOffset + 0x00) -> Seq(RegField.r(32, regStatus)),
              // Enable: 读写
              (baseOffset + 0x04) -> Seq(RegField(32, regEnable)),
              // Set: 读返回 Status，写 1 置位
              (baseOffset + 0x08) -> Seq(
                RegField(
                  32,
                  RegReadFn(regStatus), // 读操作：返回当前 Status
                  RegWriteFn((valid, data) => {
                      when(valid) {
                          regStatus := regStatus | data
                      }
                      true.B
                  })
                )
              ),
              // Clear: 读返回 Status，写 1 清零
              (baseOffset + 0x0c) -> Seq(
                RegField(
                  32,
                  RegReadFn(regStatus),
                  RegWriteFn((valid, data) => {
                      when(valid) {
                          regStatus := regStatus & ~data
                      }
                      true.B
                  })
                )
              )
            )
        }
        val mailboxMapping = (0 until numInterrupts).map { i =>
            val offset = MAILBOX_BASE + i * 8 // 64-bit = 8 bytes stride
            offset -> Seq(RegField(64, mailbox(i)))
        }
        node.regmap((ctrlMapping ++ mailboxMapping): _*)

        val io = IO(new Bundle {
            val intr_signals_out = Output(UInt(numInterrupts.W))
        })

        io.intr_signals_out := status.asUInt & enable.asUInt
    }
    lazy val module = new InterruptHandlerImp
}
