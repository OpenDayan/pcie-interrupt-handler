package InterruptModule

import chisel3._
import chisel3.util._
import chisel3.simulator.EphemeralSimulator._

import org.scalatest.flatspec.AnyFlatSpec
import org.scalatest.matchers.should.Matchers

import org.chipsalliance.cde.config.{Config, Parameters}
import org.chipsalliance.diplomacy.lazymodule._
import freechips.rocketchip.diplomacy.IdRange
import freechips.rocketchip.tilelink._

trait TLNativeDriverUtils {
    val beatBytes = 8 // Bus width 64-bit

    private def calculateParam(addr: BigInt, width: Int): (Int, Int) = {
        require(addr % width == 0, s"Address 0x${addr.toString(16)} is not aligned for a ${width}-byte access")

        val offset = addr.toLong % beatBytes

        val size = log2Ceil(width)

        val baseMask = (BigInt(1) << width) - 1

        val shiftedMask = (baseMask << offset.toInt).toInt

        (size, shiftedMask)
    }

    def tlWrite(tl: TLBundle, clock: Clock, addr: BigInt, data: BigInt, width: Int = 4): Unit = {
        val (size, mask) = calculateParam(addr, width)

        val offset      = addr.toLong % beatBytes
        val shiftedData = data << (offset * 8).toInt

        tl.a.valid.poke(true.B)
        tl.a.bits.opcode.poke(TLMessages.PutFullData)
        tl.a.bits.param.poke(0.U)
        tl.a.bits.size.poke(size.U)
        tl.a.bits.source.poke(0.U)
        tl.a.bits.address.poke(addr.U)
        tl.a.bits.mask.poke(mask.U)
        tl.a.bits.data.poke(shiftedData.U)
        tl.a.bits.corrupt.poke(false.B)

        while (!tl.a.ready.peek().litToBoolean) { clock.step() }
        clock.step()
        tl.a.valid.poke(false.B)

        tl.d.ready.poke(true.B)
        while (!tl.d.valid.peek().litToBoolean) { clock.step() }
        assert(tl.d.bits.opcode.peek().litValue == TLMessages.AccessAck.litValue)
        clock.step()
        tl.d.ready.poke(false.B)
    }

    def tlRead(tl: TLBundle, clock: Clock, addr: BigInt, width: Int = 4): BigInt = {
        val (size, mask) = calculateParam(addr, width)
        val offset       = addr.toLong % beatBytes

        tl.a.valid.poke(true.B)
        tl.a.bits.opcode.poke(TLMessages.Get)
        tl.a.bits.param.poke(0.U)
        tl.a.bits.size.poke(size.U)
        tl.a.bits.source.poke(0.U)
        tl.a.bits.address.poke(addr.U)
        tl.a.bits.mask.poke(mask.U)
        tl.a.bits.data.poke(0.U)

        while (!tl.a.ready.peek().litToBoolean) { clock.step() }
        clock.step()
        tl.a.valid.poke(false.B)

        tl.d.ready.poke(true.B)
        while (!tl.d.valid.peek().litToBoolean) { clock.step() }

        assert(tl.d.bits.opcode.peek().litValue == TLMessages.AccessAckData.litValue)
        val rawData = tl.d.bits.data.peek().litValue
        clock.step()
        tl.d.ready.poke(false.B)

        val realData = (rawData >> (offset * 8).toInt) & ((BigInt(1) << (width * 8)) - 1)
        realData
    }
}

class InterruptModuleTestHarness(
    base:          BigInt,
    numInterrupts: Int = 32,
    groupSize:     Int = 32
  )(
    implicit p:    Parameters)
    extends LazyModule {
    val client = TLClientNode(
      Seq(TLMasterPortParameters.v1(Seq(TLMasterParameters.v1(name = "test-client", sourceId = IdRange(0, 1)))))
    )
    val dut    = LazyModule(new InterruptModule(base, numInterrupts, groupSize))

    dut.node := client

    class InterruptModuleTestHarnessImp extends LazyModuleImp(this) {
        val io = IO(new Bundle {
            val tl          = Flipped(client.out(0)._1.cloneType)
            val usr_irq_req = Output(UInt(((numInterrupts + groupSize - 1) / groupSize).W))
            val usr_irq_ack = Input(UInt(((numInterrupts + groupSize - 1) / groupSize).W))
        })

        io.tl <> client.out(0)._1
        io.usr_irq_req            := dut.module.io.usr_irq_req
        dut.module.io.usr_irq_ack := io.usr_irq_ack
    }

    lazy val module = new InterruptModuleTestHarnessImp
}

class InterruptModuleSpec extends AnyFlatSpec with Matchers with TLNativeDriverUtils {

    behavior.of("InterruptModule")
    implicit val p: Parameters = new Config(Parameters.empty)

    // Base address defined in default is 0x0
    val BASE_ADDR = 0x0

    it should "trigger XDMA interrupt for IRQ 0 (Group 0)" in {
        // Need at least 1 interrupt
        val numIrqs = 32
        simulate(LazyModule(new InterruptModuleTestHarness(base = BASE_ADDR, numInterrupts = numIrqs)).module) { dut =>
            dut.reset.poke(true.B)
            dut.clock.step(10)
            dut.reset.poke(false.B)
            dut.clock.step(5)

            // Initialize ACK to 0
            dut.io.usr_irq_ack.poke(0.U)

            val ADDR_STATUS_SET = BASE_ADDR + 0x08
            val ADDR_ENABLE_SET = BASE_ADDR + 0x10

            // Enable IRQ 0
            tlWrite(dut.io.tl, dut.clock, ADDR_ENABLE_SET, 1) // Bit 0

            // Set IRQ 0
            tlWrite(dut.io.tl, dut.clock, ADDR_STATUS_SET, 1)

            // Expect Group 0 active -> bit 0 of usr_irq_req -> 1
            dut.io.usr_irq_req.peek().litValue should be(1)
        }
    }

    it should "trigger XDMA interrupt for IRQ 32 (Group 1)" in {
        // Need at least 33 interrupts to have Group 1 (32+1)
        // With groupSize=32, IRQ 32 is in group 1.
        val numIrqs = 65
        simulate(LazyModule(new InterruptModuleTestHarness(base = BASE_ADDR, numInterrupts = numIrqs)).module) { dut =>
            dut.reset.poke(true.B)
            dut.clock.step(10)
            dut.reset.poke(false.B)
            dut.clock.step(5)

            dut.io.usr_irq_ack.poke(0.U)

            val BANK1_OFFSET    = 0x20
            val ADDR_STATUS_SET = BASE_ADDR + BANK1_OFFSET + 0x08
            val ADDR_ENABLE_SET = BASE_ADDR + BANK1_OFFSET + 0x10

            // Enable IRQ 32 (Bit 0 of Bank 1)
            tlWrite(dut.io.tl, dut.clock, ADDR_ENABLE_SET, 1)

            // Set IRQ 32
            tlWrite(dut.io.tl, dut.clock, ADDR_STATUS_SET, 1)

            // Expect Group 1 active -> bit 1 of usr_irq_req -> 2
            dut.io.usr_irq_req.peek().litValue should be(2)
        }
    }

    it should "trigger XDMA interrupt for IRQ 64 (Group 2)" in {
        // Need at least 65 interrupts to have Group 2 (64+1)
        val numIrqs = 96
        simulate(LazyModule(new InterruptModuleTestHarness(base = BASE_ADDR, numInterrupts = numIrqs)).module) { dut =>
            dut.reset.poke(true.B)
            dut.clock.step(10)
            dut.reset.poke(false.B)
            dut.clock.step(5)

            dut.io.usr_irq_ack.poke(0.U)

            val BANK2_OFFSET    = 0x40
            val ADDR_STATUS_SET = BASE_ADDR + BANK2_OFFSET + 0x08
            val ADDR_ENABLE_SET = BASE_ADDR + BANK2_OFFSET + 0x10

            // Enable IRQ 64 (Bit 0 of Bank 2)
            tlWrite(dut.io.tl, dut.clock, ADDR_ENABLE_SET, 1)

            // Set IRQ 64
            tlWrite(dut.io.tl, dut.clock, ADDR_STATUS_SET, 1)

            // Expect Group 2 active -> bit 2 of usr_irq_req -> 4
            dut.io.usr_irq_req.peek().litValue should be(4)
        }
    }

    it should "not trigger interrupt if not enabled" in {
        val numIrqs = 32
        simulate(LazyModule(new InterruptModuleTestHarness(base = BASE_ADDR, numInterrupts = numIrqs)).module) { dut =>
            dut.reset.poke(true.B)
            dut.clock.step(10)
            dut.reset.poke(false.B)
            dut.clock.step(5)

            dut.io.usr_irq_ack.poke(0.U)

            val ADDR_ENABLE_SET = BASE_ADDR + 0x10
            val ADDR_STATUS_SET = BASE_ADDR + 0x08

            // Ensure Enable is 0 (Write 0)
            tlWrite(dut.io.tl, dut.clock, ADDR_ENABLE_SET, 0)

            // Set IRQ 0
            tlWrite(dut.io.tl, dut.clock, ADDR_STATUS_SET, 1)

            // Expect 0
            dut.io.usr_irq_req.peek().litValue should be(0)

            // Now Enable
            tlWrite(dut.io.tl, dut.clock, ADDR_ENABLE_SET, 1)
            dut.io.usr_irq_req.peek().litValue should be(1)
        }
    }
}
