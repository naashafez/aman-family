import copy,httpx,pytest
from aman.provider_lifecycle import subscription_request,retrieve_subscription,checkout_subscription
KEY='sk_test_'+'x'*20;SID='cs_test_sample123';SUB='sub_sample123';PRICE='price_sample123'
BASE={'id':SUB,'object':'subscription','livemode':False,'status':'active','cancel_at_period_end':False,'items':{'has_more':False,'data':[{'quantity':1,'price':{'id':PRICE,'livemode':False}}]}}
CHECKOUT={'id':SID,'livemode':False,'mode':'subscription','status':'complete','payment_status':'paid','subscription':SUB}
def client(sub=BASE,checkout=CHECKOUT):
    def respond(req):
        assert req.method=='GET' and req.url.host=='api.stripe.com'
        return httpx.Response(200,json=checkout if 'checkout/sessions' in str(req.url) else sub)
    return httpx.Client(transport=httpx.MockTransport(respond),follow_redirects=False)
@pytest.mark.parametrize('state',['trialing','active','past_due','canceled','unpaid','paused','incomplete','incomplete_expired'])
def test_states(state):
    with client({**BASE,'status':state}) as c:assert checkout_subscription(c,KEY,SID,PRICE)=={'mode':'test_only','status':state,'cancel_at_period_end':False,'entitlement_changed':False}
@pytest.mark.parametrize('changes',[{'livemode':True},{'id':'sub_other123'},{'status':'unknown'},{'cancel_at_period_end':1},{'items':{'has_more':True,'data':[]}}])
def test_invalid_subscription(changes):
    with client({**BASE,**changes}) as c,pytest.raises(ValueError):checkout_subscription(c,KEY,SID,PRICE)
@pytest.mark.parametrize('changes',[{'livemode':True},{'status':'open'},{'payment_status':'unpaid'},{'mode':'payment'},{'subscription':None}])
def test_invalid_checkout(changes):
    with client(checkout={**CHECKOUT,**changes}) as c,pytest.raises(ValueError):checkout_subscription(c,KEY,SID,PRICE)
def test_wrong_price_and_quantity():
    for changes in ({'quantity':2},{'price':{'id':'price_wrong123','livemode':False}},{'price':{'id':PRICE,'livemode':True}}):
        sub=copy.deepcopy(BASE);sub['items']['data'][0].update(changes)
        with client(sub) as c,pytest.raises(ValueError):checkout_subscription(c,KEY,SID,PRICE)
def test_live_key_rejected():
    with pytest.raises(ValueError):subscription_request('sk_live_'+'x'*20,SUB)
