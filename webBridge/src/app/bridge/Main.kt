package app.bridge

import kotlin.system.exitProcess

/** Starts the bridge and runs until the process ends. */
fun main(args: Array<String>) {
    if ("--help" in args) return println(USAGE.trim())
    val config = try {
        parseArguments(args.toList())
    } catch (e: IllegalArgumentException) {
        System.err.println("${e.message}\n\n${USAGE.trim()}")
        exitProcess(2)
    }
    val bridge = BridgeServer(config)
    bridge.start()
    println("The bridge listens on ${config.bind}:${bridge.port}")
    println("Pages: ${config.origins.joinToString()}")
    println("Servers: ${config.targets.joinToString { "${it.host}:${it.port}" + if (it.tls) "" else " (not encrypted)" }}")
    bridge.awaitClose()
}
