import SwiftUI
import UserNotifications

// Kept alive for the whole application, including while Settings is closed.
@MainActor final class DisconnectAlerts:NSObject,UNUserNotificationCenterDelegate {
    static let shared=DisconnectAlerts()
    static let preference="NotifyUnexpectedDisconnect"

    var openSync:(()->Void)?
    func signIn(){
        let content=UNMutableNotificationContent()
        content.title="Recording sync needs sign-in"
        content.body="Open Settings → Recording sync to reconnect."
        UNUserNotificationCenter.current().add(UNNotificationRequest(identifier:"C2Link.syncLogin",content:content,trigger:nil),withCompletionHandler:nil)
    }
    nonisolated func userNotificationCenter(_ center:UNUserNotificationCenter,didReceive response:UNNotificationResponse) async{
        if response.notification.request.identifier=="C2Link.syncLogin"{await MainActor.run{openSync?()}}
    }
    func start(){
        UNUserNotificationCenter.current().delegate=self
        NotificationCenter.default.addObserver(self,selector:#selector(lost(_:)),
            name:Notification.Name("C2LinkUnexpectedDisconnect"),object:nil)
    }

    @objc private func lost(_ event:Notification){
        guard UserDefaults.standard.bool(forKey:Self.preference) else{return}
        let content=UNMutableNotificationContent()
        content.title="C2 Pro disconnected"
        content.body="Bluetooth connection lost. Live readings are unavailable until the meter reconnects."
        content.sound = .default
        let request=UNNotificationRequest(identifier:"C2Link.meterLost",content:content,trigger:nil)
        UNUserNotificationCenter.current().add(request,withCompletionHandler:nil)
    }

    nonisolated func userNotificationCenter(_ center:UNUserNotificationCenter,
        willPresent notification:UNNotification) async -> UNNotificationPresentationOptions {
        [.banner,.sound]
    }
}

struct DisconnectPreference:View {
    @AppStorage(DisconnectAlerts.preference) private var enabled=false
    @Environment(\.scenePhase) private var phase
    @State private var requesting=false
    @State private var message=""
    private func change(_ on:Bool){
        message=""
        guard on else{enabled=false;return}
        requesting=true
        Task{
            defer{requesting=false}
            do{
                enabled=try await UNUserNotificationCenter.current().requestAuthorization(options:[.alert,.sound])
                if !enabled {message="Allow C2 Link notifications in System Settings, then enable this option."}
            }catch{enabled=false;message=error.localizedDescription}
        }
    }
    var body:some View{
        VStack(alignment:.leading,spacing:6){
            HStack{
                SettingsText("Notify on unexpected disconnect")
                Spacer()
                Toggle("Notify on unexpected disconnect",isOn:Binding(get:{enabled},set:change))
                    .labelsHidden().controlSize(.small).disabled(requesting)
            }.help("Show one notification if a connected meter loses its Bluetooth link.")
            if !message.isEmpty{
                HStack{
                    Text(message).font(.callout).foregroundStyle(TileInk.secondary)
                    Spacer()
                    Button("Notification Settings…"){
                        if let url=URL(string:"x-apple.systempreferences:com.apple.Notifications-Settings.extension"){
                            NSWorkspace.shared.open(url)
                        }
                    }
                }
            }
        }.task(id:phase){
            guard phase == .active,enabled else{return}
            let settings=await UNUserNotificationCenter.current().notificationSettings()
            if settings.authorizationStatus == .denied && enabled{
                enabled=false
                message="Notifications are disabled for C2 Link in System Settings."
            }
        }
    }
}
