# Protocol references

Current vendor snapshot and source reuse: see [MIGRATION.md](MIGRATION.md), [vendor/LICENSE](vendor/LICENSE), [vendor/NOTICE](vendor/NOTICE), and [vendor/THIRD_PARTY_NOTICES.md](vendor/THIRD_PARTY_NOTICES.md). The notes below describe the earlier independent implementation and its reference provenance; the current vendor engine retains its original package namespace.

The Java wire framing implementation was developed against the format descriptions and behavior in the following MIT-licensed mCarPlay source files (commit `a9faadf9c3f0745e0c98c271006878ad3456df0d`):

- `iap2/Iap2LinkPacket.kt` (`a1619a0d2fb2a17ca4bfc1350d38ded76a4329ab`)
- `iap2/Iap2Csm.kt` (`d5657d423c0cedcadd7c73e776eeb1ce674389f2`)
- `iap2/Iap2LinkEngine.kt` (`c8e347224000869424b855011f2a8d3f757bced5`, isolated Kotlin candidate imported with namespace and attribution changes)
- `Iap2LinkEngineTest.kt` (`7aef14768074cc92b7ea78a4d4b312d719d8b434`, upstream tests imported into the Helper test source set; upstream `Iap2Csm.kt` is retained as a test dependency only)
- `airplay/RtspFramer.kt` (`64a1338acae62ca5f3c934d0af22749a0957785f`)
- `airplay/PairingClients.kt` (`1279c870f7ae0fba56592096ec58659f5ac52076`), `AirPlayCrypto.kt` (`8482d643fe4126e36b569932485f5ba07dc80561`), `ControlCipher.kt` (`32365f25dea4685c563a9953754738bb4fd5ed6b`), and `Tlv8.kt` (`87a722495eb20db2892b40377ca46d34c400a409`): format and transcript references for independent Java implementations using JCA. No optional-signature or setup-rejection fallback is imported.
- `airplay/Srp6aClient.kt` (`6223e03ed28e389c840f6cb5806354a964ebfcfc`): SRP group and transcript format reference; the new implementation requires an explicit user code and does not adopt the reference's fixed code. `Iap2LinkEngine.kt` additionally exposes a pending-control count to the bounded stream adapter.

Source: https://github.com/wangxso/mcarplay/tree/a9faadf9c3f0745e0c98c271006878ad3456df0d

Upstream CarDeck: https://github.com/shaonialife/cardeck

The upstream MIT notice is reproduced below. No precompiled native library, firmware, authentication identity, key material, certificate, or reference authentication session implementation is included. The imported link engine claims independent reimplementation in its upstream comments; file-level provenance and full runtime security review remain release gates. The upstream threaded transport wrapper is not imported because it includes raw traffic logs and an unbounded receive queue. This notice is not a grant of rights to any Apple technology.

MIT License

Copyright (c) 2026 lizhihua

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
