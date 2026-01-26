package InterruptHandler

import chisel3._
import chisel3.simulator.EphemeralSimulator._
import org.scalatest.flatspec.AnyFlatSpec
import org.scalatest.matchers.should.Matchers

class InterruptHandlerSpec extends AnyFlatSpec with Matchers {
    behavior.of("InterruptHandler")

    def resetDut(dut: InterruptHandler): Unit = {
        dut.reset.poke(true.B)
        dut.clock.step()
        dut.reset.poke(false.B)
    }

    val testInterruptCounts = Seq(32, 64, 96)

    testInterruptCounts.foreach { num_interrupts =>
        val regWidth   = InterruptHandler.getRegisterWidth(num_interrupts)
        val statusAddr = InterruptHandler.getStatusAddr(num_interrupts)
        val enableAddr = InterruptHandler.getEnableAddr(num_interrupts)
        val setAddr    = InterruptHandler.getSetAddr(num_interrupts)
        val clearAddr  = InterruptHandler.getClearAddr(num_interrupts)

        it should s"initialize registers to zero (num_interrupts=$num_interrupts)" in {
            simulate(new InterruptHandler(num_interrupts)) { dut =>
                resetDut(dut)
                dut.io.intr_signals.expect(0.U(regWidth.W))

                // Check status register
                dut.io.regbus.addr.poke(statusAddr.U)
                dut.io.regbus.ren.poke(true.B)
                dut.clock.step()
                dut.io.regbus.rdata.expect(0.U(regWidth.W))

                // Check enable register
                dut.io.regbus.addr.poke(enableAddr.U)
                dut.io.regbus.ren.poke(true.B)
                dut.clock.step()
                dut.io.regbus.rdata.expect(0.U(regWidth.W))
            }
        }

        it should s"write to and read from the enable register (num_interrupts=$num_interrupts)" in {
            simulate(new InterruptHandler(num_interrupts)) { dut =>
                resetDut(dut)
                val testValue = if (regWidth <= 32) "hAAAAAAAA".U(regWidth.W) else "hAAAAAAAAAAAAAAAA".U(regWidth.W)

                // Write to enable register
                dut.io.regbus.addr.poke(enableAddr.U)
                dut.io.regbus.wdata.poke(testValue)
                dut.io.regbus.wen.poke(true.B)
                dut.clock.step()
                dut.io.regbus.wen.poke(false.B)

                // Read back from enable register
                dut.io.regbus.ren.poke(true.B)
                dut.io.regbus.addr.poke(enableAddr.U)
                dut.clock.step()
                dut.io.regbus.rdata.expect(testValue)
            }
        }

        it should s"set and clear status bits (num_interrupts=$num_interrupts)" in {
            simulate(new InterruptHandler(num_interrupts)) { dut =>
                resetDut(dut)
                val setVal         = if (regWidth <= 32) "h55555555".U(regWidth.W) else "h5555555555555555".U(regWidth.W)
                val clearVal       = if (regWidth <= 32) "h0000FFFF".U(regWidth.W) else "h000000000000FFFF".U(regWidth.W)
                val expectedStatus =
                    if (regWidth <= 32) "h55550000".U(regWidth.W) else "h5555555555550000".U(regWidth.W)

                // Set bits
                dut.io.regbus.addr.poke(setAddr.U)
                dut.io.regbus.wdata.poke(setVal)
                dut.io.regbus.wen.poke(true.B)
                dut.clock.step()
                dut.io.regbus.wen.poke(false.B)

                // Read status
                dut.io.regbus.addr.poke(statusAddr.U)
                dut.io.regbus.ren.poke(true.B)
                dut.clock.step()
                dut.io.regbus.rdata.expect(setVal)

                // Clear bits
                dut.io.regbus.addr.poke(clearAddr.U)
                dut.io.regbus.wdata.poke(clearVal)
                dut.io.regbus.wen.poke(true.B)
                dut.clock.step()
                dut.io.regbus.wen.poke(false.B)

                // Read status back
                dut.io.regbus.addr.poke(statusAddr.U)
                dut.io.regbus.ren.poke(true.B)
                dut.clock.step()
                dut.io.regbus.rdata.expect(expectedStatus)
            }
        }

        it should s"assert intr_signals when status and enable bits match (num_interrupts=$num_interrupts)" in {
            simulate(new InterruptHandler(num_interrupts)) { dut =>
                resetDut(dut)
                // Enable bit 0 and 1
                dut.io.regbus.addr.poke(enableAddr.U)
                dut.io.regbus.wdata.poke(3.U(regWidth.W))
                dut.io.regbus.wen.poke(true.B)
                dut.clock.step()

                // Set status bit 1 and 2
                dut.io.regbus.addr.poke(setAddr.U)
                dut.io.regbus.wdata.poke(6.U(regWidth.W))
                dut.io.regbus.wen.poke(true.B)
                dut.clock.step()
                dut.io.regbus.wen.poke(false.B)

                // intr_signals should be (3 & 6) = 2
                dut.io.intr_signals.expect(2.U(regWidth.W))
            }
        }
    }
}
