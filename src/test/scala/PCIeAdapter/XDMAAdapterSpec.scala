package PCIeAdapter

import chisel3._
import chisel3.util._
import chisel3.simulator.EphemeralSimulator._

import org.scalatest.flatspec.AnyFlatSpec
import org.scalatest.matchers.should.Matchers

import org.chipsalliance.cde.config.{Config, Parameters}
import org.chipsalliance.diplomacy.lazymodule._
import freechips.rocketchip.interrupts._

class XDMAInterruptAdapterTestHarness(
    numIrqs:    Int,
    groupSize:  Int
  )(
    implicit p: Parameters)
    extends LazyModule {
    val intSource = IntSourceNode(IntSourcePortSimple(num = numIrqs))
    val dut       = LazyModule(new XDMAInterruptAdapter(groupSize))

    dut.intNode := intSource

    class XDMAInterruptAdapterTestHarnessImp extends LazyModuleImp(this) {
        val io = IO(new Bundle {
            val irq_in      = Input(UInt(numIrqs.W))
            val usr_irq_req = Output(UInt(dut.module.totalGroups.W))
            val usr_irq_ack = Input(UInt(dut.module.totalGroups.W))
        })

        val (intBundle, _) = intSource.out(0)
        intBundle.zip(io.irq_in.asBools).foreach { case (int, signal) => int := signal }

        io.usr_irq_req            := dut.module.io.usr_irq_req
        dut.module.io.usr_irq_ack := io.usr_irq_ack
    }

    lazy val module = new XDMAInterruptAdapterTestHarnessImp
}

class XDMAInterruptAdapterSpec extends AnyFlatSpec with Matchers {

    behavior.of("XDMAInterruptAdapter")
    implicit val p: Parameters = new Config(Parameters.empty)

    it should "aggregate interrupts into a single group (groupSize=32, numIrqs=32)" in {
        val NUM_IRQS   = 32
        val GROUP_SIZE = 32

        simulate(LazyModule(new XDMAInterruptAdapterTestHarness(NUM_IRQS, GROUP_SIZE)).module) { dut =>
            dut.reset.poke(true.B)
            dut.clock.step(5)
            dut.reset.poke(false.B)
            dut.clock.step(1)

            // Initial state: all 0
            dut.io.irq_in.poke(0.U)
            dut.io.usr_irq_req.peek().litValue should be(0)

            // Test each bit in the group
            for (i <- 0 until NUM_IRQS) {
                dut.io.irq_in.poke((BigInt(1) << i).U)
                dut.io.usr_irq_req.peek().litValue should be(1)
            }

            // Test multiple bits
            dut.io.irq_in.poke(0xffff.U)
            dut.io.usr_irq_req.peek().litValue should be(1)

            // Back to 0
            dut.io.irq_in.poke(0.U)
            dut.io.usr_irq_req.peek().litValue should be(0)
        }
    }

    it should "handle multiple groups (groupSize=32, numIrqs=64)" in {
        val NUM_IRQS   = 64
        val GROUP_SIZE = 32

        simulate(LazyModule(new XDMAInterruptAdapterTestHarness(NUM_IRQS, GROUP_SIZE)).module) { dut =>
            dut.reset.poke(true.B)
            dut.clock.step(5)
            dut.reset.poke(false.B)

            // Group 0 (0-31)
            dut.io.irq_in.poke((BigInt(1) << 15).U)
            dut.io.usr_irq_req.peek().litValue should be(1) // Bit 0 high

            // Group 1 (32-63)
            dut.io.irq_in.poke((BigInt(1) << 45).U)
            dut.io.usr_irq_req.peek().litValue should be(2) // Bit 1 high

            // Both groups
            dut.io.irq_in.poke(((BigInt(1) << 15) | (BigInt(1) << 45)).U)
            dut.io.usr_irq_req.peek().litValue should be(3) // Bit 0 and 1 high

            // Clear
            dut.io.irq_in.poke(0.U)
            dut.io.usr_irq_req.peek().litValue should be(0)
        }
    }

    it should "handle 16 groups (max limit) (groupSize=1, numIrqs=16)" in {
        val NUM_IRQS   = 16
        val GROUP_SIZE = 1

        simulate(LazyModule(new XDMAInterruptAdapterTestHarness(NUM_IRQS, GROUP_SIZE)).module) { dut =>
            dut.reset.poke(true.B)
            dut.clock.step(5)
            dut.reset.poke(false.B)

            for (i <- 0 until NUM_IRQS) {
                dut.io.irq_in.poke((BigInt(1) << i).U)
                dut.io.usr_irq_req.peek().litValue should be(BigInt(1) << i)
            }
        }
    }

    it should "throw requirement error if groups > 16 (groupSize=1, numIrqs=17)" in {
        val NUM_IRQS   = 17
        val GROUP_SIZE = 1

        val caught = intercept[IllegalArgumentException] {
            simulate(LazyModule(new XDMAInterruptAdapterTestHarness(NUM_IRQS, GROUP_SIZE)).module) { _ => }
        }
        caught.getMessage should include("XDMA supports up to 16 user interrupts")
    }

    it should "work with unusual group sizes (groupSize=5, numIrqs=13)" in {
        val NUM_IRQS   = 13
        val GROUP_SIZE = 5
        // Total groups = (13 + 5 - 1) / 5 = 17 / 5 = 3 (incorrect calculation in head, let's re-eval: 13/5 = 2.6 -> 3 groups)
        // Group 0: 0-4
        // Group 1: 5-9
        // Group 2: 10-12

        simulate(LazyModule(new XDMAInterruptAdapterTestHarness(NUM_IRQS, GROUP_SIZE)).module) { dut =>
            dut.reset.poke(true.B)
            dut.clock.step(5)
            dut.reset.poke(false.B)

            // Group 0
            dut.io.irq_in.poke(1.U)
            dut.io.usr_irq_req.peek().litValue should be(1)

            // Group 1
            dut.io.irq_in.poke((1 << 5).U)
            dut.io.usr_irq_req.peek().litValue should be(2)

            // Group 2
            dut.io.irq_in.poke((1 << 12).U)
            dut.io.usr_irq_req.peek().litValue should be(4)

            // Mix
            dut.io.irq_in.poke(((1 << 1) | (1 << 8)).U)
            dut.io.usr_irq_req.peek().litValue should be(3)
        }
    }
}
