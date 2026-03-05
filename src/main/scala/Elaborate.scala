import chisel3._
import org.chipsalliance.cde.config.Parameters
import org.chipsalliance.diplomacy.lazymodule._
import InterruptModule.XDMAInterruptModule

object Elaborate extends App {
    implicit val p: Parameters = Parameters.empty

    val interruptModule = LazyModule(
      new XDMAInterruptModule(
        base          = 0x0,
        numInterrupts = 32,
        groupSize     = 32,
        totalSize     = 0x10000
      )
    )
    val firtoolOptions  = Array(
      "--lowering-options=" + List(
        "disallowLocalVariables",
        "disallowPackedArrays",
        "locationInfoStyle=wrapInAtSquareBracket"
      ).mkString(","),
      "-disable-all-randomization",
      "-strip-debug-info"
    )
    circt.stage.ChiselStage.emitSystemVerilogFile(
      interruptModule.module,
      Array("--target-dir", "generated"),
      firtoolOptions
    )
}
