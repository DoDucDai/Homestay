package com.homestay.controller;

import com.homestay.api.*;
import com.homestay.security.AppUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.sql.*;
import java.time.*;
import java.util.*;
import static com.homestay.controller.BookingWork.*;

@RestController
@RequestMapping("/api/admin/expenses")
public class OperatingExpenses {
    private final Clock clock;
    public OperatingExpenses(Clock clock){this.clock=clock;}
    static final Set<String> CATEGORIES=Set.of("Utilities","Cleaning","Payroll","Supplies","Maintenance","Rent","Marketing","Other");

    @PostMapping
    public Map<String,Object> add(@AuthenticationPrincipal AppUser actor,@RequestBody Map<String,Object> body,
                                  @RequestHeader(value="Idempotency-Key",required=false) String requestKey){
        return save(actor,null,body,key(requestKey));
    }
    @PutMapping("/{id}")
    public Map<String,Object> edit(@AuthenticationPrincipal AppUser actor,@PathVariable int id,@RequestBody Map<String,Object> body){
        return save(actor,Input.id(id),body,null);
    }

    private Map<String,Object> save(AppUser actor,Integer id,Map<String,Object> body,String requestKey){
        admin(actor);
        fields(body,"propertyId","expenseDate","category","amount","note","revision","voided");
        int property=Input.integer(body,"propertyId",1,Integer.MAX_VALUE);
        long value=Input.money(body,"amount",true);
        String category=Input.oneOf(Input.text(body,"category",20,true,null),CATEGORIES,"Loại chi phí");
        String note=Input.text(body,"note",500,false,"");
        LocalDate date;
        try{date=LocalDate.parse(Input.text(body,"expenseDate",10,true,null));}
        catch(DateTimeException e){throw ApiErrors.invalid("Ngày ghi chi phí không hợp lệ.");}
        if(date.getYear()<1900||date.isAfter(HourlyStay.now(clock).toLocalDate()))throw ApiErrors.invalid("Chọn ngày đã phát sinh chi phí.");
        if(!(body.getOrDefault("voided",false) instanceof Boolean voided)||voided&&id==null)throw ApiErrors.invalid("Trạng thái khoản chi không hợp lệ.");
        return transaction(c->{
            PropertyController.require(c,property);
            int expense;
            if(id==null){
                var prior=one(c,"SELECT expense_id FROM dbo.OperatingExpenses WITH(UPDLOCK,HOLDLOCK) WHERE created_by=? AND request_key=?",actor.userId(),requestKey);
                if(prior!=null){
                    int priorId=number(prior,"expense_id");
                    var original=GuestQuoteService.decode((String)one(c,"SELECT snapshot_json FROM dbo.ExpenseHistory WHERE expense_id=? AND revision=1",priorId).get("snapshot_json"));
                    if(number(original,"propertyId")!=property||!date.toString().equals(original.get("expenseDate"))||
                        !category.equals(original.get("category"))||amount(original,"amount").longValue()!=value||!note.equals(original.get("note")))
                        conflict("EXPENSE_RETRY","Lần lưu trước có nội dung khác. Tải lại danh sách để kiểm tra.");
                    return Map.of("expenseId",priorId,"replayed",true);
                }
                expense=insert(c,"INSERT dbo.OperatingExpenses(property_id,expense_date,category,amount,note,created_by,request_key) VALUES(?,?,?,?,?,?,?)",
                    property,java.sql.Date.valueOf(date),category,value,note,actor.userId(),requestKey);
            }else{
                expense=id;
                int revision=Input.integer(body,"revision",1,Integer.MAX_VALUE);
                // Use the same expense lock as the incident link before changing its scope.
                one(c,"SELECT expense_id FROM dbo.OperatingExpenses WITH(UPDLOCK,HOLDLOCK) WHERE expense_id=?",id);
                if(one(c,"SELECT message_id FROM dbo.StayMessages WHERE expense_id=? AND (property_id<>? OR ?<>N'Maintenance' OR ?=1)",id,property,category,voided?1:0)!=null)
                    conflict("EXPENSE_LINKED","Khoản chi đã gắn với sự cố. Hãy giữ nguyên cơ sở và loại bảo trì.");
                int changed=voided
                    ?update(c,"UPDATE dbo.OperatingExpenses SET voided=1,revision=revision+1 WHERE expense_id=? AND revision=? AND voided=0",id,revision)
                    :update(c,"UPDATE dbo.OperatingExpenses SET property_id=?,expense_date=?,category=?,amount=?,note=?,revision=revision+1 WHERE expense_id=? AND revision=? AND voided=0",
                        property,java.sql.Date.valueOf(date),category,value,note,id,revision);
                if(changed!=1)conflict("EXPENSE_CHANGED","Khoản chi đã thay đổi hoặc đã hủy. Hãy tải lại kỳ báo cáo.");
            }
            var saved=one(c,SELECT+" WHERE e.expense_id=?",expense);
            update(c,"INSERT dbo.ExpenseHistory(expense_id,revision,actor_id,changed_at_utc,snapshot_json) VALUES(?,?,?,?,?)",
                expense,saved.get("revision"),actor.userId(),utc(clock),GuestQuoteService.encode(saved));
            return saved;
        });
    }
    private static final String SELECT="""
        SELECT e.expense_id AS expenseId,e.property_id AS propertyId,p.property_name AS propertyName,
               CONVERT(char(10),e.expense_date,23) AS expenseDate,e.category,e.amount,e.note,
               u.username AS createdBy,e.revision,e.voided
        FROM dbo.OperatingExpenses e JOIN dbo.Properties p ON p.property_id=e.property_id
        JOIN dbo.Users u ON u.user_id=e.created_by
        """;

    static List<Map<String,Object>> list(Connection c,LocalDate start,LocalDate end,Integer property)throws SQLException{
        return rows(c,SELECT+" WHERE e.expense_date>=? AND e.expense_date<?"+
            (property==null?"":" AND e.property_id="+Input.id(property))+" ORDER BY e.expense_date DESC,e.expense_id DESC",
            java.sql.Date.valueOf(start),java.sql.Date.valueOf(end));
    }

    @GetMapping("/{id}/history")
    public List<Map<String,Object>> history(@AuthenticationPrincipal AppUser actor,@PathVariable int id){
        admin(actor);
        return transaction(c->{
            var entries=rows(c,"""
                SELECT h.snapshot_json,u.username AS editor,CONVERT(char(19),h.changed_at_utc,126)+'Z' AS changedAt
                FROM dbo.ExpenseHistory h JOIN dbo.Users u ON u.user_id=h.actor_id
                WHERE h.expense_id=? ORDER BY h.revision DESC
                """,Input.id(id));
            for(var entry:entries)entry.put("expense",GuestQuoteService.decode((String)entry.remove("snapshot_json")));
            return entries;
        });
    }
}
