import Foundation

@main struct ViewerChecks {
    static func main() throws {
        let header=Data("time,power\r\n".utf8)
        var csv=ViewerCSV(header)
        var expected=header
        for index in 0..<10000 {
            let bytes=Data("\(index),\(index%20)\r\n".utf8)
            let previous=csv
            csv=csv.appending(bytes)
            if index%200==0 {precondition(previous.data==expected)}
            expected.append(bytes)
            precondition(csv.count==expected.count && csv.header==header)
        }
        precondition(csv.data==expected)
        let big=Data(repeating:1,count:300000)
        precondition(csv.appending(big).data==expected+big)
        precondition(ViewerCSV(Data()).header==nil)
        let position=ViewerPosition(start:100,left:110,span:50,following:false)
        let restored=try JSONDecoder().decode(ViewerPosition.self,from:JSONEncoder().encode(position))
        precondition(restored==position && restored.fits(100,60))
        precondition(!restored.fits(100,59) && !restored.fits(99,100))
        precondition(!ViewerPosition(start:0,left:0,span:0,following:false).fits(0,10))
        print("10,000 incremental CSV updates, immutable exports and window restoration bounds passed")
    }
}
