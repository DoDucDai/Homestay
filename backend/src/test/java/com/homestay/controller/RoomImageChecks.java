package com.homestay.controller;

import com.homestay.api.ApiProblem;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.charset.StandardCharsets;
import javax.imageio.ImageIO;

public final class RoomImageChecks {
    private static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
    private static void invalid(byte[] data) {
        try { RoomImage.read(new ByteArrayInputStream(data));throw new AssertionError("Invalid image accepted"); }
        catch(ApiProblem problem){check(problem.status==400,"Wrong validation response");}
    }
    static byte[] sample(String type)throws IOException {
        var out=new ByteArrayOutputStream();
        var source=new BufferedImage(2000,1000,BufferedImage.TYPE_INT_RGB);
        check(ImageIO.write(source,type,out),"No image writer");
        return out.toByteArray();
    }
    public static void main(String[] args)throws Exception {
        byte[] jpg=sample("jpeg");
        var bytes=new ByteArrayOutputStream();
        bytes.write(jpg,0,2);
        byte[] comment="private-location".getBytes(StandardCharsets.US_ASCII);
        bytes.write(new byte[]{-1,-2,0,(byte)(comment.length+2)});
        bytes.write(comment);
        bytes.write(jpg,2,jpg.length-2);
        for(var data:new byte[][]{bytes.toByteArray(),sample("png")}){
            var normalized=RoomImage.read(new ByteArrayInputStream(data));
            for(var encoded:new byte[][]{normalized.full(),normalized.thumb()}){
                int width=encoded==normalized.full()?1600:480;
                var image=ImageIO.read(new ByteArrayInputStream(encoded));
                check(image.getWidth()==width && image.getHeight()==width/2,"Wrong image size");
                check(encoded[0]==-1 && encoded[1]==-40,"Expected JPEG");
                check(!new String(encoded,StandardCharsets.ISO_8859_1).contains("private-location"),"Original metadata retained");
            }
        }
        invalid(new byte[RoomImage.LIMIT+1]);
        invalid(new byte[]{-1,-40,-1,1});
        invalid(sample("gif"));
        invalid("<svg/>".getBytes(StandardCharsets.UTF_8));
        System.out.println("PASS JPEG/PNG normalization, thumbnail sizing, metadata removal, invalid and oversized input");
    }
}
