package com.homestay.controller;

import com.homestay.api.ApiErrors;
import javax.imageio.*;
import javax.imageio.stream.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.*;

/** Only newly encoded RGB pixels reach storage. Never retain original metadata or file names. */
record RoomImage(byte[] full,byte[] thumb) {
    static final int LIMIT = 5*1024*1024;

    static RoomImage read(InputStream input) {
        try {
            byte[] bytes=input.readNBytes(LIMIT+1);
            if(bytes.length>LIMIT)throw ApiErrors.invalid("Mỗi ảnh tối đa 5 MB.");
            try(var stream=new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
                var readers=ImageIO.getImageReaders(stream);
                if(!readers.hasNext())throw ApiErrors.invalid("Không đọc được ảnh JPEG hoặc PNG.");
                var reader=readers.next();
                try {
                    String format=reader.getFormatName();
                    if(!"jpeg".equalsIgnoreCase(format) && !"png".equalsIgnoreCase(format))
                        throw ApiErrors.invalid("Máy chủ chỉ nhận JPEG hoặc PNG.");
                    reader.setInput(stream,true,true);
                    int width=reader.getWidth(0),height=reader.getHeight(0);
                    if(width>12000 || height>12000 || (long)width*height>40_000_000)
                        throw ApiErrors.invalid("Độ phân giải ảnh quá lớn.");
                    var params=reader.getDefaultReadParam();
                    int step=Math.max(1,Math.max(width,height)/1600);
                    params.setSourceSubsampling(step,step,0,0);
                    var decoded=reader.read(0,params);
                    byte[] full=jpeg(decoded,1600);
                    if(full.length>512*1024)full=jpeg(decoded,1100);
                    return new RoomImage(full,jpeg(decoded,480));
                } finally {reader.dispose();}
            }
        } catch(IOException | IllegalArgumentException e) {
            throw ApiErrors.invalid("Ảnh bị lỗi hoặc định dạng không được hỗ trợ.");
        }
    }

    private static byte[] jpeg(BufferedImage image,int limit) throws IOException {
        double scale=Math.min(1d,(double)limit/Math.max(image.getWidth(),image.getHeight()));
        int w=Math.max(1,(int)Math.round(image.getWidth()*scale));
        int h=Math.max(1,(int)Math.round(image.getHeight()*scale));
        var rgb=new BufferedImage(w,h,BufferedImage.TYPE_INT_RGB);
        var g=rgb.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.drawImage(image,0,0,w,h,Color.WHITE,null);
        } finally {g.dispose();}
        var out=new ByteArrayOutputStream();
        try(var stream=new MemoryCacheImageOutputStream(out)) {
            if(!ImageIO.write(rgb,"jpeg",stream))throw new IOException("JPEG encoder missing");
        }
        return out.toByteArray();
    }
}
