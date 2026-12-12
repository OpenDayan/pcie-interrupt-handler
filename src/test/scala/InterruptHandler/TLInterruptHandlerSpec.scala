package InterruptHandler

import chisel3._
import chisel3.util._
import chisel3.simulator.EphemeralSimulator._

import org.scalatest.flatspec.AnyFlatSpec
import org.scalatest.matchers.should.Matchers

import org.chipsalliance.cde.config.{Config, Parameters}
import org.chipsalliance.diplomacy.lazymodule._
import freechips.rocketchip.diplomacy.IdRange
import freechips.rocketchip.tilelink._
import freechips.rocketchip.interrupts._

trait TLNativeDriverUtils {
    val beatBytes = 8 // 总线位宽 64-bit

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

class TLInterruptHandlerTestHarness(
    baseAddr:   BigInt,
    numIrqs:    Int
  )(
    implicit p: Parameters)
    extends LazyModule {
    val client  = TLClientNode(
      Seq(
        TLMasterPortParameters.v1(
          Seq(
            TLMasterParameters.v1(
              name     = "test-client",
              sourceId = IdRange(0, 1)
            )
          )
        )
      )
    )
    val dut     = LazyModule(new TLInterruptHandler(baseAddr, numIrqs))
    val intSink = IntSinkNode(IntSinkPortSimple())

    dut.node := client
    intSink  := dut.intNode

    class TLInterruptHandlerTestHarnessImp extends LazyModuleImp(this) {
        val io = IO(new Bundle {
            val tl  = Flipped(client.out(0)._1.cloneType)
            val irq = Output(UInt(dut.realNumInterrupts.W))
        })

        dontTouch(io.tl)
        dontTouch(io.irq)

        io.tl <> client.out(0)._1

        val (intBundle, _) = intSink.in(0)
        io.irq := intBundle.asUInt
    }

    lazy val module = new TLInterruptHandlerTestHarnessImp
}

class TLInterruptHandlerSpec extends AnyFlatSpec with Matchers with TLNativeDriverUtils {

    behavior.of("TLInterruptHandler")
    implicit val p: Parameters = new Config(Parameters.empty)

    it should "read and write Enable and Set registers" in {
        val BASE_ADDR = 0x1000
        val NUM_IRQS  = 32

        simulate(LazyModule(new TLInterruptHandlerTestHarness(BASE_ADDR, NUM_IRQS)).module) { dut =>
            dut.reset.poke(true.B)
            dut.clock.step(10)
            dut.reset.poke(false.B)
            dut.clock.step(5)

            val ADDR_ENABLE     = BASE_ADDR + 0x04
            val ADDR_STATUS_SET = BASE_ADDR + 0x08
            val ADDR_ENABLE_SET = BASE_ADDR + 0x10

            // Enable
            tlWrite(dut.io.tl, dut.clock, ADDR_ENABLE_SET, 1)
            tlRead(dut.io.tl, dut.clock, ADDR_ENABLE) should be(1)

            // Set
            tlWrite(dut.io.tl, dut.clock, ADDR_STATUS_SET, 1)
            dut.io.irq.peek().litValue should be(1)
        }
    }

    it should "apply both masks when a 64-bit write selects Set and Clear" in {
        val base = 0x1000
        simulate(LazyModule(new TLInterruptHandlerTestHarness(base, 32)).module) { dut =>
            dut.reset.poke(true.B)
            dut.clock.step(10)
            dut.reset.poke(false.B)
            dut.clock.step(5)

            for ((setAddr, readAddr) <- Seq((base + 0x08, base), (base + 0x10, base + 0x04))) {
                tlWrite(dut.io.tl, dut.clock, setAddr, 1, width = 8)
                tlRead(dut.io.tl, dut.clock, readAddr) should be(1)

                // Set bits 1 and 2, clear bits 0 and 2. Clear wins for bit 2.
                val data = (BigInt(5) << 32) | 6
                tlWrite(dut.io.tl, dut.clock, setAddr, data, width = 8)
                tlRead(dut.io.tl, dut.clock, readAddr) should be(2)
            }
            dut.io.irq.peek().litValue should be(2)
        }
    }

    it should "handle Clear register correctly" in {
        val BASE_ADDR = 0x1000
        val NUM_IRQS  = 32

        simulate(LazyModule(new TLInterruptHandlerTestHarness(BASE_ADDR, NUM_IRQS)).module) { dut =>
            dut.reset.poke(true.B)
            dut.clock.step(10)
            dut.reset.poke(false.B)
            dut.clock.step(5)

            val ADDR_STATUS = BASE_ADDR + 0x00
            val ADDR_SET    = BASE_ADDR + 0x08
            val ADDR_CLEAR  = BASE_ADDR + 0x0c

            // Set Status
            tlWrite(dut.io.tl, dut.clock, ADDR_SET, 1)
            tlRead(dut.io.tl, dut.clock, ADDR_STATUS) should be(1)

            // Clear
            tlWrite(dut.io.tl, dut.clock, ADDR_CLEAR, 1)
            tlRead(dut.io.tl, dut.clock, ADDR_STATUS) should be(0)
        }
    }

    it should "mask interrupts when Enable is 0" in {
        val BASE_ADDR = 0x1000
        val NUM_IRQS  = 32

        simulate(LazyModule(new TLInterruptHandlerTestHarness(BASE_ADDR, NUM_IRQS)).module) { dut =>
            dut.reset.poke(true.B)
            dut.clock.step(10)
            dut.reset.poke(false.B)
            dut.clock.step(5)

            val ADDR_STATUS     = BASE_ADDR + 0x00
            val ADDR_ENABLE     = BASE_ADDR + 0x04
            val ADDR_STATUS_SET = BASE_ADDR + 0x08
            val ADDR_ENABLE_SET = BASE_ADDR + 0x10

            // 1. Set Status
            tlWrite(dut.io.tl, dut.clock, ADDR_STATUS_SET, 1)
            tlRead(dut.io.tl, dut.clock, ADDR_STATUS) should be(1)

            // 2. Verify IRQ is 0 (masked)
            dut.io.irq.peek().litValue should be(0)

            // 3. Enable
            tlWrite(dut.io.tl, dut.clock, ADDR_ENABLE_SET, 1)
            dut.io.irq.peek().litValue should be(1)
        }
    }

    it should "read and write Mailbox registers" in {
        val BASE_ADDR = 0x1000
        val NUM_IRQS  = 32

        simulate(LazyModule(new TLInterruptHandlerTestHarness(BASE_ADDR, NUM_IRQS)).module) { dut =>
            dut.reset.poke(true.B)
            dut.clock.step(10)
            dut.reset.poke(false.B)
            dut.clock.step(5)

            // For 32 IRQs, ctrlBlockSize = 32 (0x20)
            val MAILBOX_BASE   = 0x20
            val ADDR_MAILBOX_0 = BASE_ADDR + MAILBOX_BASE
            val TEST_DATA      = BigInt("DEADBEEFCAFEBABE", 16)

            tlWrite(dut.io.tl, dut.clock, ADDR_MAILBOX_0, TEST_DATA, width = 8)
            tlRead(dut.io.tl, dut.clock, ADDR_MAILBOX_0, width = 8) should be(TEST_DATA)
        }
    }

    it should "support more than 32 interrupts (64 IRQs)" in {
        val BASE_ADDR = 0x1000
        val NUM_IRQS  = 64

        simulate(LazyModule(new TLInterruptHandlerTestHarness(BASE_ADDR, NUM_IRQS)).module) { dut =>
            dut.reset.poke(true.B)
            dut.clock.step(10)
            dut.reset.poke(false.B)
            dut.clock.step(5)

            // 64 IRQs => 2 banks of control regs.
            // Bank 0: 0x00 - 0x14
            // Bank 1: 0x20 - 0x34 (Offset 0x20 per bank)

            val BANK1_OFFSET      = 0x20
            val ADDR_STATUS_SET_1 = BASE_ADDR + BANK1_OFFSET + 0x08
            val ADDR_ENABLE_SET_1 = BASE_ADDR + BANK1_OFFSET + 0x10

            // Enable Interrupt 32 (Bit 0 of Bank 1)
            tlWrite(dut.io.tl, dut.clock, ADDR_ENABLE_SET_1, 1)

            // Set Interrupt 32
            tlWrite(dut.io.tl, dut.clock, ADDR_STATUS_SET_1, 1)

            // Verify IRQ 32
            val irqValue = dut.io.irq.peek().litValue
            val expected = BigInt(1) << 32

            irqValue should be(expected)
        }
    }
}
