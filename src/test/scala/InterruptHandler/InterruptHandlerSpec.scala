package InterruptHandler

import chisel3._
import chisel3.simulator.EphemeralSimulator._ // 使用这一代最新的仿真器
import org.scalatest.flatspec.AnyFlatSpec
import org.scalatest.matchers.should.Matchers

class InterruptHandlerSpec extends AnyFlatSpec with Matchers {

    trait InterruptHandlerTestUtils {
        def dut: InterruptHandler

        def reset(): Unit = {
            dut.reset.poke(true.B)
            dut.clock.step()
            dut.reset.poke(false.B)
            dut.clock.step()
        }

        def busWrite(addr: BigInt, data: BigInt): Unit = {
            dut.io.reg_bus.addr.poke(addr.U)
            dut.io.reg_bus.wdata.poke(data.U)
            dut.io.reg_bus.wen.poke(true.B)
            dut.io.reg_bus.ren.poke(false.B)
            dut.clock.step()
            dut.io.reg_bus.wen.poke(false.B)
        }

        def busRead(addr: BigInt): BigInt = {
            dut.io.reg_bus.addr.poke(addr.U)
            dut.io.reg_bus.wen.poke(false.B)
            dut.io.reg_bus.ren.poke(true.B)
            dut.clock.step()
            val data = dut.io.reg_bus.rdata.peek().litValue
            dut.io.reg_bus.ren.poke(false.B)
            data
        }
    }

    "InterruptHandler" should "support basic read/write on Enable registers" in {
        val numInts = 32
        simulate(new InterruptHandler(num_interrupts = numInts)) { d =>
            val utils = new InterruptHandlerTestUtils { val dut = d }
            import utils._

            reset()

            val regSize     = 4
            val ENABLE_BASE = regSize

            busRead(ENABLE_BASE) should be(0)

            val testPattern = BigInt("A5A5A5A5", 16)
            busWrite(ENABLE_BASE, testPattern)

            busRead(ENABLE_BASE) should be(testPattern)

            val testPattern2 = BigInt("5A5A5A5A", 16)
            busWrite(ENABLE_BASE, testPattern2)
            busRead(ENABLE_BASE) should be(testPattern2)
        }
    }

    it should "correctly handle SET and CLEAR logic for Status" in {
        simulate(new InterruptHandler(num_interrupts = 32)) { d =>
            val utils = new InterruptHandlerTestUtils { val dut = d }
            import utils._

            reset()

            val regSize     = 4
            val STATUS_BASE = 0
            val SET_BASE    = regSize * 2 // 0x08
            val CLEAR_BASE  = regSize * 3 // 0x0C
            busRead(STATUS_BASE) should be(0)
            busWrite(SET_BASE, 0x11)
            busRead(STATUS_BASE) should be(0x11)
            busWrite(SET_BASE, 0x02)
            busRead(STATUS_BASE) should be(0x13)
            busWrite(CLEAR_BASE, 0x01)
            busRead(STATUS_BASE) should be(0x12)
            busWrite(SET_BASE, 0)
            busRead(STATUS_BASE) should be(0x12)
        }
    }

    it should "generate interrupt signals only when Status and Enable bits are both set" in {
        simulate(new InterruptHandler(num_interrupts = 32)) { d =>
            val utils = new InterruptHandlerTestUtils { val dut = d }
            import utils._

            reset()

            val regSize     = 4
            val ENABLE_BASE = regSize
            val SET_BASE    = regSize * 2

            busWrite(SET_BASE, 1)
            busWrite(ENABLE_BASE, 0)
            d.io.intr_signals.peek().litValue should be(0)
            busWrite(ENABLE_BASE, 1)
            d.io.intr_signals.peek().litValue should be(1)
            busWrite(ENABLE_BASE, 3)
            d.io.intr_signals.peek().litValue should be(1)
            busWrite(SET_BASE, 2)
            d.io.intr_signals.peek().litValue should be(3)
        }
    }

    it should "correctly read/write 64-bit Mailbox data with correct strides" in {
        val numInts = 32
        simulate(new InterruptHandler(num_interrupts = numInts)) { d =>
            val utils = new InterruptHandlerTestUtils { val dut = d }
            import utils._

            reset()

            val regSize      = 4
            val MAILBOX_BASE = regSize * 4 // 16 (0x10)

            val data0 = BigInt("DEADBEEFCAFEBABE", 16)
            busWrite(MAILBOX_BASE, data0)
            busRead(MAILBOX_BASE) should be(data0)

            val mailbox1Addr = MAILBOX_BASE + 8
            val data1        = BigInt("123456789ABCDEF0", 16)
            busWrite(mailbox1Addr, data1)
            busRead(mailbox1Addr) should be(data1)

            busRead(MAILBOX_BASE) should be(data0)

            val lastMailboxAddr = MAILBOX_BASE + 31 * 8
            val dataLast        = BigInt(1)
            busWrite(lastMailboxAddr, dataLast)
            busRead(lastMailboxAddr) should be(dataLast)
        }
    }

    it should "handle multiple status words correctly (num_interrupts > 32)" in {
        val numInts = 64
        simulate(new InterruptHandler(num_interrupts = numInts)) { d =>
            val utils = new InterruptHandlerTestUtils { val dut = d }
            import utils._

            reset()

            val numWords = 2
            val regSize  = numWords * 4

            val SET_BASE = regSize * 2

            val setAddr_word1    = SET_BASE + 4
            val statusAddr_word1 = 4

            busWrite(setAddr_word1, 1)
            busRead(statusAddr_word1) should be(1)

            val enableAddr_word1 = regSize + 4
            busWrite(enableAddr_word1, 1)

            val intr = d.io.intr_signals.peek().litValue
            intr should be(BigInt(1) << 32)
        }
    }
}
