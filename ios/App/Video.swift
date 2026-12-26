import Foundation
import VideoToolbox
import CoreMedia

final class VideoSender {
    private var encoder:VTCompressionSession?
    private var width=0
    private var height=0
    private let queue=DispatchQueue(label:"kr.local.alpha.frame",qos:.userInteractive)
    private let slot=DispatchSemaphore(value:2)
    func consume(_ sample:CMSampleBuffer) {
        guard let image=CMSampleBufferGetImageBuffer(sample),slot.wait(timeout:.now()) == .success else{return}
        let pts=CMSampleBufferGetPresentationTimeStamp(sample)
        queue.async { [weak self] in self?.push(image,pts) }
    }
    func stop(){
        queue.sync {
            if let encoder {
                VTCompressionSessionCompleteFrames(encoder,untilPresentationTimeStamp:.invalid)
                VTCompressionSessionInvalidate(encoder)
            }
            encoder=nil
        }
    }
    private func push(_ image:CVPixelBuffer,_ pts:CMTime){
        let w=CVPixelBufferGetWidth(image),h=CVPixelBufferGetHeight(image)
        if w != width || h != height || encoder==nil {
            if let old=encoder {VTCompressionSessionInvalidate(old)}
            width=w;height=h
            let ratio=min(1.0,1920.0/Double(max(w,h)))
            let ew=Int32(Double(w)*ratio/2)*2,eh=Int32(Double(h)*ratio/2)*2
            var created:VTCompressionSession?
            let status=VTCompressionSessionCreate(allocator:nil,width:ew,height:eh,codecType:kCMVideoCodecType_H264,
                encoderSpecification:nil,imageBufferAttributes:nil,compressedDataAllocator:nil,
                outputCallback:nil,refcon:nil,compressionSessionOut:&created)
            guard status==noErr,let session=created else {slot.signal();return}
            encoder=session
            let options:[CFString:Any]=[
                kVTCompressionPropertyKey_RealTime:true,
                kVTCompressionPropertyKey_ProfileLevel:kVTProfileLevel_H264_ConstrainedBaseline_AutoLevel,
                kVTCompressionPropertyKey_AllowFrameReordering:false,
                kVTCompressionPropertyKey_MaxKeyFrameInterval:45,
                kVTCompressionPropertyKey_AverageBitRate:6500000
            ]
            VTSessionSetProperties(session,propertyDictionary:options as CFDictionary)
            VTCompressionSessionPrepareToEncodeFrames(session)
        }
        guard let encoder else {slot.signal();return}
        let force=AlphaNeedsKeyframe() != 0
        let options:[CFString:Any]=[kVTEncodeFrameOptionKey_ForceKeyFrame:force]
        let result=VTCompressionSessionEncodeFrame(encoder,imageBuffer:image,presentationTimeStamp:pts,
            duration:.invalid,frameProperties:options as CFDictionary,infoFlagsOut:nil){[slot] status,_,buffer in
                defer{slot.signal()}
                guard status==noErr,let buffer else{return}
                Self.send(buffer)
            }
        if result != noErr {slot.signal()}
    }
    private static func send(_ sample:CMSampleBuffer){
        guard let format=CMSampleBufferGetFormatDescription(sample),
              let block=CMSampleBufferGetDataBuffer(sample) else{return}
        let size=CMBlockBufferGetDataLength(block)
        guard size>4 && size<16*1024*1024 else{return}
        var bytes=[UInt8](repeating:0,count:size)
        guard CMBlockBufferCopyDataBytes(block,atOffset:0,dataLength:size,destination:&bytes)==noErr else{return}
        let dimensions=CMVideoFormatDescriptionGetDimensions(format)
        var pos=0,key=false,payload=Data()
        while pos+4<=size {
            var n=0
            for k in 0..<4 { n=(n<<8)|Int(bytes[pos+k]) }
            pos+=4
            guard n>0,pos+n<=size else{return}
            if bytes[pos] & 31 == 5 { key=true }
            payload.append(contentsOf:[0,0,0,1]);payload.append(contentsOf:bytes[pos..<pos+n])
            pos+=n
        }
        var frame=Data()
        if key {
            for index in 0..<2 {
                var ptr:UnsafePointer<UInt8>?,length=0
                guard CMVideoFormatDescriptionGetH264ParameterSetAtIndex(format,parameterSetIndex:index,
                    parameterSetPointerOut:&ptr,parameterSetSizeOut:&length,parameterSetCountOut:nil,
                    nalUnitHeaderLengthOut:nil)==noErr,let ptr else{return}
                frame.append(contentsOf:[0,0,0,1]);frame.append(ptr,count:length)
            }
        }
        frame.append(payload)
        frame.withUnsafeMutableBytes { buffer in
            AlphaFrame(buffer.baseAddress,Int32(buffer.count),dimensions.width,dimensions.height,key ? 1 : 0)
        }
    }
}
