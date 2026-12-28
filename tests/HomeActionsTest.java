/* SPDX-License-Identifier: Apache-2.0 */
import com.sixcast.receiver.core.HomeActions;
import com.sixcast.receiver.core.HomeActions.Action;

final class HomeActionsTest {
    static void run(){
        for(boolean automatic:new boolean[]{false,true})
            for(boolean paused:new boolean[]{false,true})
                for(int peers:new int[]{0,1,3,8}){
                    HomeActions idle=HomeActions.resolve(false,false,false,automatic,paused,peers);
                    CoreTest.check(idle.primary==(peers>0?Action.CHOOSE:Action.SEARCH),"discovered phones must be selectable even with automatic discovery off");
                    CoreTest.check(idle.secondary==Action.MANUAL,"manual connection remains available while idle");
                    HomeActions connected=HomeActions.resolve(true,true,false,automatic,paused,peers);
                    CoreTest.check(connected.primary==Action.RESUME&&connected.secondary==Action.DISCONNECT,"return from CarLife offers resume without recreating a session");
                    HomeActions connecting=HomeActions.resolve(true,false,false,automatic,paused,peers);
                    CoreTest.check(connecting.primary==Action.NONE&&connecting.secondary==Action.DISCONNECT,"connecting cannot start a second connection but can be cancelled");
                    HomeActions closing=HomeActions.resolve(true,true,true,automatic,paused,peers);
                    CoreTest.check(closing.primary==Action.NONE&&closing.secondary==Action.NONE,"cleanup overrides stale first-frame and discovery state");
                }
        CoreTest.check(HomeActions.resolve(false,true,false,true,false,0).primary==Action.SEARCH,"stale frame without session never offers projection resume");
        CoreTest.check(HomeActions.resolve(false,false,false,true,true,0).primaryLabel.equals("恢复自动连接"),"paused auto-connection offers recovery");
        CoreTest.check(HomeActions.resolve(false,false,false,false,true,0).primaryLabel.equals("重新搜索手机"),"manual-only mode must not promise automatic connection");
    }
}
