package habitat;

import java.io.IOException;
import java.net.URI;
import java.util.concurrent.*;
import static habitat.IdentityTest.check;
import static habitat.CodexLogin.Result.*;

public final class LoginTest {
    static final String APPROVED="https://auth.openai.com/oauth/authorize?state=not-recorded";
    static final CodexLogin.Browser NEVER=uri->{throw new AssertionError("unexpected browser");};
    static OfflineChannel fixture(){
        var c=new OfflineChannel();c.signedOut=true;return c;
    }
    static Session session(OfflineChannel c){return new Session(()->c,null,"synthetic");}
    static void idle(OfflineChannel c){
        check(c.prompts.isEmpty()&&c.turnParams.isEmpty()&&c.starts.get()==0&&c.resumes.get()==0,"login acquired writer");
    }
    public static void main(String[] args)throws Exception{
        for(String url:new String[]{"http://chatgpt.com/login","file:/tmp/login","https://evil.invalid/chatgpt.com",
                "https://auth.openai.com@evil.invalid/","https://chatgpt.com.evil.invalid","https://chatgpt.com:8443/",
                "https://user@auth.openai.com"})check(!CodexLogin.official(URI.create(url)),"unsafe URL accepted");
        check(CodexLogin.official(URI.create(APPROVED))&&CodexLogin.official(URI.create("https://chatgpt.com/auth")),"official login URL");
        var saved=new OfflineChannel();
        try(var s=new Session(()->saved,OfflineChannel.ID,"saved")){
            check(s.login(NEVER,()->false)==CONNECTED&&s.needsResume()&&saved.logins==0,"existing login");
            check(OfflineChannel.ID.equals(s.id()),"binding replaced");idle(saved);
        }
        var pendingAccount=fixture();
        try(var s=session(pendingAccount)){
            check(s.needsFirstCheck()&&pendingAccount.catalogCalls.isEmpty(),"no lookup on open");
            check(s.checkFirstSend(IdentityTest.EVENTS)==Session.Readiness.SIGNED_OUT&&s.needsFirstCheck()&&pendingAccount.logins==0,"silent check");
            for(boolean revision:new boolean[]{false,true}){
                var result=new GuidePass.Response(()->{throw new AssertionError("signed out binding");},()->false,revision);
                try{GuidePass.request(s,"local fixture",result);throw new AssertionError("signed out request");}
                catch(IOException expected){check(expected.getMessage().contains("Habitat"),"no sign-in direction");}
                idle(pendingAccount);
            }
            check(s.login(u->pendingAccount.completion("offline-login",true),()->false)==CONNECTED,"explicit login");
            check(s.needsFirstCheck()&&s.checkFirstSend(IdentityTest.EVENTS)==Session.Readiness.READY&&!s.needsFirstCheck(),"first send readiness");
            s.invalidateCheck();
            check(s.needsFirstCheck()&&s.id()==null,"check was reused after abort");
            idle(pendingAccount);
        }
        var signed=fixture();
        try(var s=session(signed)){
            check(s.login(uri->{
                check(uri.toString().equals(APPROVED),"browser target changed");
                signed.completion("stale",false);
                signed.completion("offline-login",true);
            },()->false)==CONNECTED&&s.id()==null,"login failed");
            check(signed.logins==1&&signed.cancels==0&&signed.catalogCalls.size()==2,"account not rechecked");
            check(s.catalog("").find("fixture-pro")!=null,"model list after success");
            check(s.login(NEVER,()->false)==CONNECTED&&signed.logins==1,"unnecessary reauth");idle(signed);
        }
        var failed=fixture();
        try(var s=session(failed)){
            failed.url="https://chatgpt.com.evil.invalid";
            check(s.login(NEVER,()->false)==FAILED&&failed.cancels==1,"redirected");
            failed.url=APPROVED;
            check(s.login(u->{throw new IOException("redacted");},()->false)==BROWSER&&failed.cancels==2,"browser failing");
            check(s.login(u->failed.completion("offline-login",false),()->false)==FAILED,"failed callback");
            check(s.login(u->{failed.completion("offline-login",true);failed.signedOut=true;},()->false)==FAILED,"false success");
            check(s.login(NEVER,()->true)==CANCELLED,"early cancel");idle(failed);
        }
        var wait=fixture();
        try(var s=session(wait)){
            var latch=new CountDownLatch(1);
            var pending=CompletableFuture.supplyAsync(()->s.login(u->latch.countDown(),()->false));
            check(latch.await(4,TimeUnit.SECONDS),"missing browser");
            var other=fixture();
            try(var second=session(other)){check(second.login(NEVER,()->false)==OTHER_WINDOW,"duplicate browser");idle(other);}
            s.stop();check(pending.get(4,TimeUnit.SECONDS)==CANCELLED&&wait.cancels==1,"cancel notification lost");
            check(s.login(u->wait.completion("offline-login",true),()->false)==CONNECTED,"retry");idle(wait);
        }
        try(var s=new Session(()->{throw new CodexLogin.MissingCli();},null,"missing")){
            check(s.login(NEVER,()->false)==MISSING,"no installation help");
        }
        System.out.println("Codex login: identity, callback, browser restrictions, cancellation, retry, no thread or turn PASS.");
    }
}
