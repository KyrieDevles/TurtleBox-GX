package com.kyriedevles.turtleboxgx.web

/**
 * The few browser objects the web app needs, declared here so the module builds with the plain Kotlin/JS standard
 * library. Everything else is reached through `dynamic`.
 */
external val window: dynamic
external val document: dynamic

external class ArrayBuffer(length: Int) {
    val byteLength: Int
}

external class Int8Array {
    constructor(buffer: ArrayBuffer, byteOffset: Int = definedExternally, length: Int = definedExternally)
    val buffer: ArrayBuffer
    val byteOffset: Int
    val length: Int
}

external class Uint8Array {
    constructor(length: Int)
    constructor(buffer: ArrayBuffer, byteOffset: Int = definedExternally, length: Int = definedExternally)
    val buffer: ArrayBuffer
    val byteOffset: Int
    val length: Int
}

