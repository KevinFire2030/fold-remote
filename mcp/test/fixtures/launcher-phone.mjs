// Contract fixture used by the stdio test. Any unexpected operation fails the test.
globalThis.fetch = async (url, init) => {
  if (url !== 'http://100.64.0.1:9425/ai/v1/action') throw Error('Unexpected endpoint');
  const {action, arguments:args} = JSON.parse(init.body);
  const pkg = args.package;
  switch (action) {
    case 'open_package':
      if (pkg === 'test.approved')
        return Response.json({package:pkg,launchRequested:true,foregroundVerified:false,state:'foreground_unverified'});
      if (pkg === 'test.denied')
        return Response.json({package:pkg,launchRequested:false,foregroundVerified:false,state:'not_allowed'});
      break;
    case 'check_package':
      if (pkg === 'test.approved') return Response.json({package:pkg,allowed:true,foregroundVerified:true,state:'foreground'});
      break;
    case 'allowed_apps':
      return Response.json({apps:[{package:'test.approved',label:'Example'}],pendingReview:null});
    case 'request_apps':
      if (args.packages.length === 1 && args.packages[0] === 'test.denied')
        return Response.json({state:'pending_local_review',requested:1});
      break;
    case 'open':
      if (args.app === 'youtube') return Response.json({launch:'requested'});
      break;
  }
  return Response.json({error:'Unexpected fixture request'},{status:400});
};
