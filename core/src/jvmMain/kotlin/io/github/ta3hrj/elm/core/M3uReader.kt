package io.github.ta3hrj.elm.core

import java.io.BufferedReader
import java.io.Reader

fun M3uParser.parse(reader: Reader): List<Channel> = parsePlaylist(reader).channels

fun M3uParser.parsePlaylist(reader: Reader): M3uParser.Result = BufferedReader(reader).useLines { parsePlaylist(it) }
