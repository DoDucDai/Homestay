// Shared, lazy sections. Only the opened section requests data.
const StayTools=(()=>{
    const node=(tag,value='',cls='')=>textNode(tag,value,cls);
    function box(cls='tools-row',...children){
        const group=node('div','',cls);group.append(...children);return group;
    }
    function input(root,label,type='text',value=''){
        const field=node(type==='select'?'select':type==='textarea'?'textarea':'input');
        if(field.tagName==='INPUT')field.type=type;
        if(type==='file')field.accept='image/jpeg,image/png,image/webp';
        else if(type==='textarea'){field.rows=3;field.maxLength=500;}
        else if(type==='number'){field.min='0';field.step='1';}
        if(value!=='')field.value=value;
        const wrap=node('label',label);wrap.append(field);root.append(wrap);
        return field;
    }
    function select(root,label,options,value){
        const el=input(root,label,'select');
        for(const [id,name] of options)el.append(selectOption(id,name));
        if(value!=null)el.value=String(value);
        return el;
    }
    function feedback(){
        const status=node('p','','tools-alert');status.setAttribute('role','alert');return status;
    }
    function button(title,handler,status,primary=false){
        const btn=actionButton(title,'btn '+(primary?'btn-primary':'btn-secondary'),async()=>{
            if(btn.disabled)return;
            btn.disabled=true;status.textContent='';
            try{await handler();}
            catch(e){status.textContent=e.message||'Không thể hoàn tất. Hãy tải lại.';}
            finally{btn.disabled=false;}
        });
        return btn;
    }
    function section(title,render){
        const root=node('details','','stay-tools');
        const body=box('tools-body'),status=feedback();
        root.append(node('summary',title),status,body);
        let version=0;
        async function refresh(){
            const id=++version;
            status.textContent='';
            body.replaceChildren(node('p','Đang tải…'));
            const content=box('tools-body');
            try{
                await render(content,refresh,status);
                if(id===version)body.replaceChildren(content);
            }catch(e){
                if(id===version){status.textContent=e.message;body.replaceChildren(button('Tải lại',refresh,status));}
            }
        }
        root.addEventListener('toggle',()=>{if(root.open)refresh();});
        return root;
    }
    function required(field,label){
        if(!field.value.trim()||!field.checkValidity()){field.focus();throw Error('Vui lòng nhập '+label+' hợp lệ.');}
        return field.value.trim();
    }
    function stat(label,value,warn=false){
        return box('tools-stat'+(warn?' warn':''),node('p',label),node('strong',value));
    }
    function link(text,href){
        const a=node('a',text,'btn btn-secondary');a.href=href;return a;
    }
    function date(raw){return String(raw||'').replace(/^(\d{4})-(\d{2})-(\d{2})T/,'$3/$2/$1 · ');}
    function image(url,caption){
        const a=node('a');a.href=url;a.target='_blank';a.rel='noopener';
        const img=node('img');img.alt=caption;img.src=url;img.loading='lazy';a.append(img);return a;
    }
    return {node,box,input,select,feedback,button,section,required,stat,link,date,image};
})();
