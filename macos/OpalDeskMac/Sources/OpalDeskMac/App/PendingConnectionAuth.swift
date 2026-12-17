import AppKit
import CoreGraphics
import OpalDeskCore
import Foundation
import Observation
import os

struct PendingConnectionAuth {
    var authToken: String = ""
    var hostForTrust: String?
    var portForTrust: UInt16?
    var deviceName: String = ""
    var deviceModel: String = ""
    var pairingSource: PairingPromptContext.Source?
}
