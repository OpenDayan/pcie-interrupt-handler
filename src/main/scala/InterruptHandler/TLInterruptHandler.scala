package InterruptHandler

import chisel3._
import chisel3.util._
import org.chipsalliance.cde.config.Parameters
import org.chipsalliance.diplomacy.lazymodule._
import freechips.rocketchip.resources.SimpleDevice
import freechips.rocketchip.diplomacy.AddressSet
import freechips.rocketchip.regmapper._
import freechips.rocketchip.tilelink.TLRegisterNode
import freechips.rocketchip.interrupts.IntSourceNode
import freechips.rocketchip.interrupts.IntSourcePortSimple

class TLInterruptHandler(
    base:          BigInt,
    numInterrupts: Int
  )(
    implicit p:    Parameters)
    extends LazyModule {

    val ctrlRegisterBytes    = 4 // 32-bit register
    val mailboxRegisterBytes = 8 // 64-bit register
    val numRegisters         = (numInterrupts + 31) / 32
    val ctrlBlockSize        = 8 * ctrlRegisterBytes * numRegisters
    val mailboxBlockSize     = numInterrupts * mailboxRegisterBytes

    val MAILBOX_BASE = ctrlBlockSize
    require((MAILBOX_BASE & 7) == 0, "MAILBOX_BASE must be aligned to 8 bytes")

    val MAX_ADDR    = MAILBOX_BASE + mailboxBlockSize
    val claimedSize = BigInt(1) << log2Ceil(MAX_ADDR)
    val mask        = claimedSize - 1

    val device = new SimpleDevice("interrupt-handler", Seq("r-project,interrupt-handler0"))
    val node   =
        TLRegisterNode(address = Seq(AddressSet(base, mask)), device = device, beatBytes = 8, concurrency = 1)

    val realNumInterrupts = numRegisters * 32
    val intNode           = IntSourceNode(IntSourcePortSimple(realNumInterrupts, resources = device.int))

    class InterruptHandlerImp extends LazyModuleImp(this) {
        val status = RegInit(VecInit(Seq.fill(numRegisters)(0.U(32.W))))
        val enable = RegInit(VecInit(Seq.fill(numRegisters)(0.U(32.W))))

        val mailbox = RegInit(VecInit(Seq.fill(numInterrupts)(1.U(64.W))))

        val ctrlMapping    = (0 until numRegisters).flatMap { i =>
            val baseOffset = i * ctrlRegisterBytes * 8
            val regStatus  = status(i)
            val regEnable  = enable(i)
            Seq(
              (baseOffset + 0x00) -> Seq(RegField.r(32, regStatus)),
              (baseOffset + 0x04) -> Seq(RegField.r(32, regEnable)),
              (baseOffset + 0x08) -> Seq(
                RegField(
                  32,
                  RegReadFn(regStatus),
                  RegWriteFn((valid, data) => {
                      when(valid) {
                          regStatus := regStatus | data
                      }
                      true.B
                  })
                )
              ),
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
              ),
              (baseOffset + 0x10) -> Seq(
                RegField(
                  32,
                  RegReadFn(regEnable),
                  RegWriteFn((valid, data) => {
                      when(valid) {
                          regEnable := regEnable | data
                      }
                      true.B
                  })
                )
              ),
              (baseOffset + 0x14) -> Seq(
                RegField(
                  32,
                  RegReadFn(regEnable),
                  RegWriteFn((valid, data) => {
                      when(valid) {
                          regEnable := regEnable & ~data
                      }
                      true.B
                  })
                )
              )
            )
        }
        val mailboxMapping = (0 until numInterrupts).map { i =>
            val offset = MAILBOX_BASE + i * mailboxRegisterBytes

            val lo_wen = WireInit(false.B)
            val lo_dat = WireInit(0.U(32.W))
            val hi_wen = WireInit(false.B)
            val hi_dat = WireInit(0.U(32.W))

            when(lo_wen && hi_wen) {
                mailbox(i) := Cat(hi_dat, lo_dat)
            }.elsewhen(hi_wen) {
                mailbox(i) := Cat(hi_dat, mailbox(i)(31, 0))
            }.elsewhen(lo_wen) {
                mailbox(i) := Cat(mailbox(i)(63, 32), lo_dat)
            }

            offset -> Seq(
              RegField(32, RegReadFn(mailbox(i)(31, 0)), RegWriteFn((v, d) => { lo_wen := v; lo_dat := d; true.B })),
              RegField(32, RegReadFn(mailbox(i)(63, 32)), RegWriteFn((v, d) => { hi_wen := v; hi_dat := d; true.B }))
            )
        }
        node.regmap((ctrlMapping ++ mailboxMapping): _*)

        val (intSignals, _) = intNode.out(0)
        intSignals := VecInit((status.asUInt & enable.asUInt).asBools)
    }
    lazy val module = new InterruptHandlerImp
}
