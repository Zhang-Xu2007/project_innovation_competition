package com.competition.aiphotostudio.module_editor.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.compose.foundation.text.selection.SelectionContainer

@Composable fun AccountPanel(s:EditorUiState,v:EditorViewModel){
    if(s.message.isNotBlank()) Hint(s.message)
    if(s.user.isBlank()){
        var register by remember { mutableStateOf(true) }
        var network by remember { mutableStateOf(false) }
        var value by remember { mutableStateOf("") }
        var password by remember { mutableStateOf("") }
        Panel {
            Heading("加入 Photor")
            Rail {
                FilterChip(register,{register=true;value="";password=""},{Text("注册")})
                FilterChip(!register,{register=false;value="";password=""},{Text("登录")})
            }
            OutlinedTextField(value,{value=it.take(16)},Modifier.fillMaxWidth(),singleLine=true,
                label={Text(if(register)"昵称" else "账号 ID")})
            OutlinedTextField(password,{password=it.take(128)},Modifier.fillMaxWidth(),singleLine=true,
                label={Text("密码 · 至少 8 位")},visualTransformation=PasswordVisualTransformation())
            Row(verticalAlignment=Alignment.CenterVertically){
                Checkbox(network,{network=it;password=""});Text("使用已连接的社区服务器")
            }
            Hint(if(network)"服务器账号以 P 开头，需启动电脑服务。请使用测试密码。"
                else "本机账号以 L 开头，仅在这台手机使用。注册后请记下 ID。")
            MainButton(if(register)"注册并生成账号 ID" else "登录",value.isNotBlank() && password.trim().length>=8){
                v.auth(register,network,value,password);password=""
            }
        }
    } else {
        var target by remember {mutableStateOf("")}
        LaunchedEffect(s.user){v.contacts()}
        Panel {
            Text(v.gallery.nickname,fontSize=24.sp,fontWeight=FontWeight.Bold)
            SelectionContainer { Text("ID  "+s.user,color=Pine) }
            Hint(if(v.gallery.online)"服务器账号" else "本机账号 · 长按复制 ID")
            TextButton({v.logout()}) { Text("退出登录") }
        }
        Row(verticalAlignment=Alignment.CenterVertically){
            Heading("联系人")
            Spacer(Modifier.weight(1f))
            TextButton({v.contacts()}){Text("刷新申请")}
        }
        Row(verticalAlignment=Alignment.CenterVertically){
            OutlinedTextField(target,{target=it.take(16)},Modifier.weight(1f),singleLine=true,label={Text("对方账号 ID")})
            TextButton({v.contacts("add",target);target=""},enabled=target.isNotBlank()){Text("添加")}
        }
        if(s.people.isEmpty())Hint("输入对方 ID 发送申请，双方确认后即可互看好友动态。")
        s.people.forEach { person ->
            Row(verticalAlignment=Alignment.CenterVertically) {
                Column(Modifier.weight(1f)){
                    Text(person.name,fontWeight=FontWeight.Bold)
                    Hint(person.account+" · "+person.state)
                }
                if(person.state=="待接受")TextButton({v.contacts("accept",person.account)}){Text("接受")}
                if(person.state=="好友")TextButton({v.feed(0,profile=person.account)}){Text("空间")}
                TextButton({v.contacts("remove",person.account)}){Text(when(person.state){"已申请"->"撤回";"好友"->"移除";else->"拒绝"})}
            }
        }
    }
}
