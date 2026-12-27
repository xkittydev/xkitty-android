package com.xkitty.vpn;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.LuminanceSource;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import java.util.EnumMap;
import java.util.Map;

final class QrDecoder {
    private QrDecoder() {}
    static String decode(LuminanceSource source){
        Map<DecodeHintType,Object> hints=new EnumMap<>(DecodeHintType.class);
        hints.put(DecodeHintType.TRY_HARDER,Boolean.TRUE);
        for(LuminanceSource candidate:new LuminanceSource[]{source,source.invert()})try{
            return new QRCodeReader().decode(new BinaryBitmap(new HybridBinarizer(candidate)),hints).getText();
        }catch(Exception ignored){}
        return null;
    }
}
