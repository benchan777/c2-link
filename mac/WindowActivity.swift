import SwiftUI
import AppKit

// Scope notifications to the specific window, including separate recording windows.
struct WindowActivity:NSViewRepresentable {
    @Binding var visible:Bool
    var resizing:Binding<Bool> = .constant(false)
    final class Probe:NSView {
        var update:((Bool,Bool)->Void)?
        override func viewDidMoveToWindow(){
            super.viewDidMoveToWindow()
            let center=NotificationCenter.default
            center.removeObserver(self)
            guard let window else{return}
            for name in [NSWindow.didChangeOcclusionStateNotification,NSWindow.willStartLiveResizeNotification,
                         NSWindow.didEndLiveResizeNotification,NSWindow.didMiniaturizeNotification,
                         NSWindow.didDeminiaturizeNotification,NSWindow.didBecomeKeyNotification]{
                center.addObserver(self,selector:#selector(changed(_:)),name:name,object:window)
            }
            center.addObserver(self,selector:#selector(changed(_:)),name:NSApplication.didFinishRestoringWindowsNotification,object:nil)
            refresh()
        }
        @objc private func changed(_ note:Notification){refresh()}
        private func refresh(){
            DispatchQueue.main.async{[weak self] in
                guard let self,let window=self.window else{return}
                self.update?(window.occlusionState.contains(.visible) && !window.isMiniaturized,window.inLiveResize)
            }
        }
    }
    func makeNSView(context:Context)->Probe{Probe()}
    func updateNSView(_ view:Probe,context:Context){
        view.update={shown,dragging in
            if visible != shown{visible=shown}
            if resizing.wrappedValue != dragging{resizing.wrappedValue=dragging}
        }
    }
}
